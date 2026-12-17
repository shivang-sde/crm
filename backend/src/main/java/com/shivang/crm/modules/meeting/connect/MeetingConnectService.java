package com.shivang.crm.modules.meeting.connect;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.shivang.crm.modules.meeting.connect.ConnectMeetingClient.ConnectApiException;
import com.shivang.crm.modules.meeting.connect.ConnectMeetingClient.CreateMeetingRequest;
import com.shivang.crm.modules.meeting.connect.ConnectMeetingClient.InvitationData;
import com.shivang.crm.modules.meeting.connect.ConnectMeetingClient.MeetingData;
import com.shivang.crm.modules.meeting.connect.ConnectMeetingClient.UpdateMeetingRequest;
import com.shivang.crm.modules.meeting.entity.ConnectMeetingOperation;
import com.shivang.crm.modules.meeting.entity.ConnectMeetingOperation.OperationStatus;
import com.shivang.crm.modules.meeting.entity.ConnectMeetingOperation.OperationType;
import com.shivang.crm.modules.meeting.entity.Meeting;
import com.shivang.crm.modules.meeting.entity.Meeting.IntegrationStatus;
import com.shivang.crm.modules.meeting.entity.Meeting.MeetingStatus;
import com.shivang.crm.modules.meeting.entity.Meeting.MeetingType;
import com.shivang.crm.modules.meeting.repository.ConnectMeetingOperationRepository;
import com.shivang.crm.modules.meeting.repository.MeetingRepository;
import com.shivang.crm.shared.exception.BusinessException;
import com.shivang.crm.shared.exception.NotFoundException;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class MeetingConnectService {

    private final MeetingRepository meetingRepository;
    private final ConnectMeetingInvitationRepository invitationRepository;
    private final ConnectMeetingOperationRepository operationRepository;
    private final ConnectMeetingOperationTx operationTx;
    private final ConnectMeetingClient client;
    private final ConnectMeetingProperties properties;

    /** Bounded attempts for one durable update/cancel operation before it turns FAILED. */
    static final int MAX_OPERATION_ATTEMPTS = 5;

    public record InvitationRequest(String participantKind, String participantSourceUserId, String email, String name) { }

    // ── Create ────────────────────────────────────────────────────────────────

    /** Persist the CRM row first (caller transaction holds hooks). Ref exists before the HTTP call. */
    public void preparePending(Meeting meeting) {
        if (meeting.getConnectExternalRef() == null) {
            meeting.setConnectExternalRef(externalRefFor(meeting.getId()));
        }
        meeting.setIntegrationStatus(IntegrationStatus.PENDING);
        meeting.setIntegrationError(null);
    }

    public static String externalRefFor(UUID meetingId) {
        return "CRM-MEET-" + meetingId;
    }

    /**
     * Step B of create, called by MeetingService after the outer create
     * transaction has committed. Self-REQUIRES_NEW here would join the
     * still-open outer transaction, so this method runs without a
     * transaction of its own and relies on the repository calls each
     * running in their own transaction (Spring Data repositories are
     * transactional by default). It re-reads the committed row first.
     */
    public Meeting syncCreate(UUID meetingId, UUID tenantId, UUID actorUserId) {
        Meeting meeting = requireMeeting(meetingId, tenantId);
        return applyCreateResult(meeting, tenantId, actorUserId);
    }

    private Meeting applyCreateResult(Meeting meeting, UUID tenantId, UUID actorUserId) {
        try {
            MeetingData data = client.createMeeting(tenantId, toCreateRequest(meeting, actorUserId));
            applyMeetingData(meeting, data);
            meeting.setIntegrationStatus(IntegrationStatus.SYNCED);
            meeting.setIntegrationError(null);
            meeting.setLastSyncedAt(Instant.now());
        } catch (ConnectApiException ex) {
            meeting.setIntegrationStatus(IntegrationStatus.SYNC_FAILED);
            meeting.setIntegrationError(clip(ex.getConnectCode() + ": " + ex.getMessage()));
            log.warn("Connect create failed for meeting {} tenant {} code {}", meeting.getId(), tenantId, ex.getConnectCode());
        }
        return meetingRepository.save(meeting);
    }

    /**
     * No long transaction here (Phase 5.4-C pool fix): this method does
     * remote HTTP, so it must not hold a pooled connection while waiting.
     * Each repository call runs in its own short transaction (Spring Data
     * repositories are transactional by default), and durable intent /
     * attempt / outcome writes go through ConnectMeetingOperationTx,
     * whose REQUIRES_NEW transactions are short DB-only units. Holding a
     * transaction across the Connect call forced every cancel to consume
     * two pool connections for the full HTTP duration and starved the
     * pool (size 5) under concurrent cancels.
     */
    public Meeting retrySync(UUID meetingId, UUID tenantId, UUID actorUserId) {
        Meeting meeting = requireMeeting(meetingId, tenantId);
        if (meeting.getMeetingType() != MeetingType.VIDEO) {
            throw new BusinessException("NOT_A_VIDEO_MEETING", "Only video meetings sync to Connect.");
        }
        if (meeting.getStatus() == MeetingStatus.CANCELLED
                && "cancelled".equalsIgnoreCase(nz(meeting.getConnectStatus()))
                && meeting.getConnectMeetingId() != null) {
            return meeting;
        }
        // A pending durable update/cancel wins over a plain update retry: it is
        // reconciled with Connect by GET first (see executeOperation).
        var pending = operationRepository
                .findByTenantIdAndMeetingIdAndOperationTypeAndStatusAndDeletedFalse(
                        tenantId, meetingId, OperationType.CANCEL, OperationStatus.PENDING)
                .or(() -> operationRepository
                        .findByTenantIdAndMeetingIdAndOperationTypeAndStatusAndDeletedFalse(
                                tenantId, meetingId, OperationType.UPDATE, OperationStatus.PENDING));
        if (pending.isPresent()) {
            return executeOperation(pending.get(), tenantId);
        }
        if (meeting.getConnectExternalRef() == null) {
            meeting.setConnectExternalRef(externalRefFor(meeting.getId()));
            meetingRepository.save(meeting);
        }
        if (meeting.getConnectMeetingId() == null) {
            return applyCreateResult(meeting, tenantId, actorUserId);
        }
        return executeUpdateNow(meeting, tenantId, actorUserId);
    }

    /** No long transaction here either: GET/POST to Connect run without a held connection, and each save below is its own short repository transaction. */
    public int recoverPendingForTenant(UUID tenantId) {
        int recovered = 0;
        for (Meeting meeting : meetingRepository.findByTenantIdAndIntegrationStatus(tenantId, IntegrationStatus.PENDING)) {
            if (meeting.getMeetingType() != MeetingType.VIDEO || meeting.getConnectExternalRef() == null) {
                continue;
            }
            try {
                MeetingData existing = client.getMeeting(tenantId, meeting.getConnectExternalRef());
                applyMeetingData(meeting, existing);
                meeting.setIntegrationStatus(IntegrationStatus.SYNCED);
                meeting.setIntegrationError(null);
                meeting.setLastSyncedAt(Instant.now());
                meetingRepository.save(meeting);
                recovered++;
            } catch (ConnectApiException ex) {
                if (ex.getStatus() == 404) {
                    UUID actor = meeting.getCreatedBy();
                    applyCreateResult(meeting, tenantId, actor);
                    recovered++;
                } else {
                    log.warn("Connect recovery failed for meeting {} code {}", meeting.getId(), ex.getConnectCode());
                }
            }
        }
        return recovered;
    }

        public void syncUpdate(Meeting meeting, UUID tenantId, UUID actorUserId, boolean scheduleChanged) {
        if (meeting.getConnectMeetingId() == null) {
            return;
        }
        ConnectMeetingOperation op = recordUpdateIntent(meeting, tenantId, actorUserId);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    executeOperation(op, tenantId);
                }
            });
        } else {
            executeOperation(op, tenantId);
        }
    }

    /**
     * Persist (or reuse) the single pending UPDATE intent for this meeting.
     * Runs inside the caller's transaction so intent and CRM edit commit or
     * roll back together. A repeated update while one is pending refreshes
     * the snapshot on the same row instead of creating a second intent.
     */
    ConnectMeetingOperation recordUpdateIntent(Meeting meeting, UUID tenantId, UUID actorUserId) {
        var existing = operationRepository
                .findByTenantIdAndMeetingIdAndOperationTypeAndStatusAndDeletedFalse(
                        tenantId, meeting.getId(), OperationType.UPDATE, OperationStatus.PENDING);
        if (existing.isPresent()) {
            ConnectMeetingOperation op = existing.get();
            fillUpdatePayload(op, meeting, actorUserId);
            return operationRepository.save(op);
        }
        ConnectMeetingOperation candidate = ConnectMeetingOperation.builder()
                .tenantId(tenantId)
                .createdBy(actorUserId)
                .ownerId(actorUserId)
                .meetingId(meeting.getId())
                .operationRef(operationRefFor(meeting.getId(), OperationType.UPDATE))
                .operationType(OperationType.UPDATE)
                .actorUserId(actorUserId)
                .creatorUserId(meeting.getCreatedBy())
                .expectedVersion(meeting.getConnectVersion())
                .status(OperationStatus.PENDING)
                .attempts(0)
                .build();
        fillUpdatePayload(candidate, meeting, actorUserId);
        // The existing-pending check above runs in the caller's transaction;
        // the insert uses the repository directly so intent and CRM edit
        // commit or roll back together. The partial unique index in V79 is
        // the final guard against two concurrent intents.
        return operationRepository.save(candidate);
    }

    private void fillUpdatePayload(ConnectMeetingOperation op, Meeting meeting, UUID actorUserId) {
        op.setActorUserId(actorUserId);
        op.setCreatedBy(actorUserId);
        op.setOwnerId(actorUserId);
        op.setCreatorUserId(meeting.getCreatedBy());
        op.setExpectedVersion(meeting.getConnectVersion());
        op.setPayloadTitle(nz(meeting.getSubject()));
        op.setPayloadDescription(meeting.getDescription());
        op.setPayloadStartsAt(meeting.getStartTime());
        op.setPayloadDurationMin(durationMin(meeting));
        op.setPayloadTimezone(properties.getDefaultTimezone());
    }

    public static String operationRefFor(UUID meetingId, OperationType type) {
        return "CRM-OP-" + type.name() + "-" + meetingId;
    }

    private UpdateMeetingRequest toUpdateRequest(ConnectMeetingOperation op, Integer expectedVersion) {
        return new UpdateMeetingRequest(
                nz(op.getCreatorUserId() == null ? null : op.getCreatorUserId().toString()),
                op.getActorUserId() == null ? null : op.getActorUserId().toString(),
                op.getPayloadTitle(),
                op.getPayloadDescription(),
                op.getPayloadStartsAt() == null ? null : op.getPayloadStartsAt().toString(),
                op.getPayloadDurationMin(),
                op.getPayloadTimezone(),
                true,
                false,
                expectedVersion);
    }

    private boolean matchesPayload(MeetingData data, ConnectMeetingOperation op) {
        // An unparseable timestamp from Connect must yield "no match", never
        // throw out of reconciliation (only ConnectApiException is handled).
        Instant remoteStartsAt = null;
        if (data.startsAt() != null && !data.startsAt().isBlank()) {
            try {
                remoteStartsAt = Instant.parse(data.startsAt());
            } catch (RuntimeException ignored) {
                return false;
            }
        }
        return Objects.equals(nz(data.title()), nz(op.getPayloadTitle()))
                && Objects.equals(nz(data.description()), nz(op.getPayloadDescription()))
                && (op.getPayloadStartsAt() == null || remoteStartsAt == null
                        || Objects.equals(remoteStartsAt, op.getPayloadStartsAt()))
                && (op.getPayloadDurationMin() == null || data.durationMin() == null
                        || Objects.equals(data.durationMin(), op.getPayloadDurationMin()));
    }

    /**
     * Run one durable operation.
     * committed (afterCommit hook, cancel flow, poller, or manual retry).
     *
     * UPDATE: GET first on retry (attempts &gt; 1 after beginAttempt). If
     * Connect already matches the payload, mark applied locally with no
     * second write. If Connect has different state at a newer version,
     * fail terminally instead of overwriting it. A first attempt sends the
     * update with the expected version from the intent.
     *
     * CANCEL: GET first when the local row is not yet confirmed cancelled;
     * if Connect already says cancelled, confirm locally. Otherwise call
     * the idempotent Connect cancel. MEETING_NOT_CANCELLABLE (already
     * ended) mirrors the Phase 5.4 behaviour and marks the meeting HELD.
     *
     * Visible success is granted only after Connect confirms. Retryable
     * failures rethrow BusinessException only when attempts are exhausted
     * in the caller's flow is not required: here we leave the row PENDING
     * (or FAILED at the bound) and return the meeting unchanged, so the
     * No transaction spans this method (Phase 5.4-C pool fix): the HTTP
     * calls run with no pooled connection held, and every durable write
     * (attempt count, applied outcome, failure state) is committed by the
     * short REQUIRES_NEW units in ConnectMeetingOperationTx.
     */
    public Meeting executeOperation(ConnectMeetingOperation op, UUID tenantId) {
        Meeting meeting = requireMeeting(op.getMeetingId(), tenantId);
        ConnectMeetingOperation counted = operationTx.beginAttempt(op.getId());
        int attempt = counted.getAttempts();
        try {
            MeetingData fresh = null;
            if (attempt > 1 || isRetry(op)) {
                fresh = client.getMeeting(tenantId, meeting.getConnectExternalRef());
            }
            if (op.getOperationType() == OperationType.UPDATE) {
                if (fresh != null && fresh.version() != null && op.getExpectedVersion() != null
                        && !fresh.version().equals(op.getExpectedVersion())) {
                    if (matchesPayload(fresh, op)) {
                        applyMeetingData(meeting, fresh);
                        markSynced(meeting);
                        operationTx.markAppliedAndSyncMeeting(op.getId(), meeting);
                        return meeting;
                    }
                    operationTx.markRetryableFailure(op.getId(), meeting.getId(),
                            "MEETING_VERSION_CONFLICT: Connect has newer changes that do not match this update.", true);
                    meeting.setIntegrationStatus(IntegrationStatus.SYNC_FAILED);
                    meeting.setIntegrationError("MEETING_VERSION_CONFLICT: Connect has newer changes.");
                    return meeting;
                }
                MeetingData data = client.updateMeeting(tenantId, meeting.getConnectExternalRef(),
                        toUpdateRequest(op, op.getExpectedVersion()));
                applyMeetingData(meeting, data);
                markSynced(meeting);
                operationTx.markAppliedAndSyncMeeting(op.getId(), meeting);
                return meeting;
            }
            // CANCEL
            if (fresh != null && "cancelled".equalsIgnoreCase(nz(fresh.status()))) {
                applyMeetingData(meeting, fresh);
                meeting.setStatus(MeetingStatus.CANCELLED);
                meeting.setUpdatedBy(op.getActorUserId());
                markSynced(meeting);
                operationTx.markAppliedAndSyncMeeting(op.getId(), meeting);
                return meeting;
            }
            try {
                MeetingData data = client.cancelMeeting(tenantId, meeting.getConnectExternalRef(),
                        nz(op.getCreatorUserId() == null ? null : op.getCreatorUserId().toString()),
                        nz(op.getActorUserId() == null ? null : op.getActorUserId().toString()));
                applyMeetingData(meeting, data);
                meeting.setStatus(MeetingStatus.CANCELLED);
                meeting.setUpdatedBy(op.getActorUserId());
                markSynced(meeting);
                operationTx.markAppliedAndSyncMeeting(op.getId(), meeting);
                return meeting;
            } catch (ConnectApiException ex) {
                if ("MEETING_NOT_CANCELLABLE".equals(ex.getConnectCode())) {
                    meeting.setUpdatedBy(op.getActorUserId());
                    operationTx.markCancelEnded(op.getId(), meeting);
                    log.info("Connect meeting {} already ended; local status HELD", meeting.getId());
                    return meeting;
                }
                throw ex;
            }
        } catch (ConnectApiException ex) {
            if (isVersionConflict(ex)) {
                // One GET-reconcile in the same attempt: match -> applied,
                // different newer state -> terminal FAILED (no blind replay).
                try {
                    MeetingData fresh = client.getMeeting(tenantId, meeting.getConnectExternalRef());
                    if (op.getOperationType() == OperationType.UPDATE && matchesPayload(fresh, op)) {
                        applyMeetingData(meeting, fresh);
                        markSynced(meeting);
                        operationTx.markAppliedAndSyncMeeting(op.getId(), meeting);
                        return meeting;
                    }
                } catch (ConnectApiException getEx) {
                    ex = getEx;
                }
                operationTx.markRetryableFailure(op.getId(), meeting.getId(),
                        clip(ex.getConnectCode() + ": " + ex.getMessage()), true);
                meeting.setIntegrationStatus(IntegrationStatus.SYNC_FAILED);
                meeting.setIntegrationError(clip(ex.getConnectCode() + ": " + ex.getMessage()));
                return meeting;
            }
            boolean exhausted = attempt >= MAX_OPERATION_ATTEMPTS || !ex.isRetryable();
            operationTx.markRetryableFailure(op.getId(), meeting.getId(),
                    clip(ex.getConnectCode() + ": " + ex.getMessage()), exhausted);
            meeting.setIntegrationStatus(IntegrationStatus.SYNC_FAILED);
            meeting.setIntegrationError(clip(ex.getConnectCode() + ": " + ex.getMessage()));
            return meeting;
        }
    }

    private boolean isRetry(ConnectMeetingOperation op) {
        return op.getAttempts() > 0;
    }

    private void markSynced(Meeting meeting) {
        meeting.setIntegrationStatus(IntegrationStatus.SYNCED);
        meeting.setIntegrationError(null);
        meeting.setLastSyncedAt(Instant.now());
    }

    private Meeting executeUpdateNow(Meeting meeting, UUID tenantId, UUID actorUserId) {
        ConnectMeetingOperation op = recordUpdateIntent(meeting, tenantId, actorUserId);
        return executeOperation(op, tenantId);
    }
    // ── Cancel ───────────────────────────────────────────────────────────────
    /**
     * Cancel a synced meeting durably (Phase 5.4-A).
     *
     * The intent row is committed in its own transaction BEFORE the Connect
     * call, so a timeout, a restart, or a later local save failure cannot
     * lose it. executeOperation reconciles by GET before any retry, and
     * Connect cancel is idempotent, so a repeated cancel confirms the same
     * outcome. The local meeting is marked CANCELLED only after Connect
     * confirms. On failure the operation stays PENDING (bounded retries in
     * the poller/manual retry) or turns FAILED at the bound, and the meeting
     * shows SYNC_FAILED with the safe error; the failure state is committed
     * No long transaction here (Phase 5.4-C pool fix): the intent commits in
     * ConnectMeetingOperationTx before any HTTP call, and executeOperation
     * itself holds no connection during Connect I/O.
     */
    public Meeting cancelMeeting(UUID meetingId, UUID tenantId, UUID actorUserId) {
        Meeting meeting = requireMeeting(meetingId, tenantId);
        if (meeting.getConnectMeetingId() == null) {
            meeting.cancel(actorUserId);
            return meetingRepository.save(meeting);
        }
        // Already confirmed cancelled (repeat cancel): Connect cancel is
        // idempotent and the durable series already reported APPLIED.
        // Return the confirmed row instead of inserting a second intent
        // with the same stable operation ref (uq_connect_operation_ref).
        if (meeting.getStatus() == MeetingStatus.CANCELLED
                && "cancelled".equalsIgnoreCase(nz(meeting.getConnectStatus()))) {
            return meeting;
        }
        // A pending CANCEL intent means a prior attempt is still unresolved;
        // reuse the same series rather than minting a duplicate ref.
        var pending = operationRepository
                .findByTenantIdAndMeetingIdAndOperationTypeAndStatusAndDeletedFalse(
                        tenantId, meetingId, OperationType.CANCEL, OperationStatus.PENDING);
        if (pending.isPresent()) {
            return executeOperation(pending.get(), tenantId);
        }
        // Intent commits in its own REQUIRES_NEW transaction before any HTTP
        // call, so a timeout, restart, or later local failure cannot lose it.
        ConnectMeetingOperation op = operationTx.recordIntent(ConnectMeetingOperation.builder()
                .tenantId(tenantId)
                .createdBy(actorUserId)
                .ownerId(actorUserId)
                .meetingId(meeting.getId())
                .operationRef(operationRefFor(meeting.getId(), OperationType.CANCEL))
                .operationType(OperationType.CANCEL)
                .actorUserId(actorUserId)
                .creatorUserId(meeting.getCreatedBy())
                .status(OperationStatus.PENDING)
                .attempts(0)
                .build());
        Meeting result = executeOperation(op, tenantId);
        // Read the durable outcome: executeOperation ran early-return paths
        // whose op instance in this transaction may not reflect the tx bean's
        // committed state.
        var fresh = operationRepository.findById(op.getId());
        OperationStatus outcome = fresh.map(ConnectMeetingOperation::getStatus).orElse(op.getStatus());
        if (outcome == OperationStatus.APPLIED) {
            return result;
        }
        String err = fresh.map(ConnectMeetingOperation::getLastError).orElse(null);
        if (outcome == OperationStatus.FAILED) {
            throw new BusinessException("CONNECT_CANCEL_FAILED",
                    "Connect did not cancel this meeting: " + nz(err));
        }
        throw new BusinessException("CONNECT_CANCEL_PENDING",
                "Cancellation is recorded and will be retried. Connect has not confirmed it yet.");
    }

    // ── Invitations ──────────────────────────────────────────────────────────

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ConnectMeetingInvitation createInvitation(UUID meetingId, UUID tenantId, UUID actorUserId, InvitationRequest request) {
        Meeting meeting = requireMeeting(meetingId, tenantId);
        if (meeting.getConnectMeetingId() == null) {
            throw new BusinessException("MEETING_NOT_SYNCED", "Sync this video meeting to Connect before inviting guests.");
        }
        String kind = request.participantKind() == null ? "guest" : request.participantKind().trim().toLowerCase();
        if (!"guest".equals(kind) && !"internal".equals(kind)) {
            throw new BusinessException("INVITATION_KIND_INVALID", "Guest or internal invitation only.");
        }
        String ref = "CRM-INV-" + meetingId + "-" + UUID.randomUUID();
        invitationRepository.findByTenantIdAndMeetingIdAndExternalInvitationRefAndDeletedFalse(tenantId, meetingId, ref)
                .ifPresent(existing -> { throw new BusinessException("INVITATION_REF_CONFLICT", "Invitation reference already used."); });

        Map<String, Object> body = new LinkedHashMap<>();
        // Creator is sourceUserId; the acting CRM user goes as
        // onBehalfOfSourceUserId only when different (contract 1.3).
        body.put("sourceUserId", nz(meeting.getCreatedBy() == null ? null : meeting.getCreatedBy().toString()));
        if (actorUserId != null && meeting.getCreatedBy() != null && !actorUserId.equals(meeting.getCreatedBy())) {
            body.put("onBehalfOfSourceUserId", actorUserId.toString());
        }
        body.put("externalInvitationRef", ref);
        body.put("participantType", kind);
        if ("internal".equals(kind)) {
            if (request.participantSourceUserId() == null || request.participantSourceUserId().isBlank()) {
                throw new BusinessException("INVITATION_USER_REQUIRED", "Internal invitation needs a CRM user id.");
            }
            body.put("participantSourceUserId", request.participantSourceUserId().trim());
        } else {
            if (request.email() == null || !request.email().contains("@")) {
                throw new BusinessException("INVITATION_EMAIL_INVALID", "Guest invitation needs a valid email.");
            }
            body.put("email", request.email().trim());
            if (request.name() != null && !request.name().isBlank()) body.put("name", request.name().trim());
        }

        InvitationData data = client.invite(tenantId, meeting.getConnectExternalRef(), body);
        ConnectMeetingInvitation row = ConnectMeetingInvitation.builder()
                .tenantId(tenantId)
                .createdBy(actorUserId)
                .ownerId(actorUserId)
                .meetingId(meetingId)
                .externalInvitationRef(data.externalInvitationRef() == null ? ref : data.externalInvitationRef())
                .participantKind(kind)
                .participantSourceUserId("internal".equals(kind) ? request.participantSourceUserId().trim() : null)
                .email("guest".equals(kind) ? request.email().trim() : request.email())
                .name(request.name())
                .status(data.status() == null ? "active" : data.status())
                .connectInvitationId(data.connectInvitationId())
                .guestJoinUrl(data.joinUrl())
                .build();
        return invitationRepository.save(row);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ConnectMeetingInvitation revokeInvitation(UUID meetingId, UUID tenantId, UUID actorUserId, String externalRef) {
        Meeting meeting = requireMeeting(meetingId, tenantId);
        ConnectMeetingInvitation row = invitationRepository
                .findByTenantIdAndMeetingIdAndExternalInvitationRefAndDeletedFalse(tenantId, meetingId, externalRef)
                .orElseThrow(() -> new NotFoundException("Invitation not found"));
        if (meeting.getConnectExternalRef() == null) {
            throw new BusinessException("MEETING_NOT_SYNCED", "This meeting is not synced to Connect.");
        }
        InvitationData data = client.revokeInvitation(tenantId, meeting.getConnectExternalRef(), externalRef,
                nz(meeting.getCreatedBy() == null ? null : meeting.getCreatedBy().toString()),
                actorUserId == null ? null : actorUserId.toString());
        row.setStatus(data.status() == null ? "revoked" : data.status());
        row.setGuestJoinUrl(null);
        return invitationRepository.save(row);
    }

    public List<ConnectMeetingInvitation> listInvitations(UUID meetingId, UUID tenantId) {
        requireMeeting(meetingId, tenantId);
        return invitationRepository.findByTenantIdAndMeetingIdAndDeletedFalseOrderByCreatedAtDesc(tenantId, meetingId);
    }

    // ── Mapping helpers ──────────────────────────────────────────────────────

    private void applyMeetingData(Meeting meeting, MeetingData data) {
        if (data.connectMeetingId() != null) meeting.setConnectMeetingId(data.connectMeetingId());
        if (data.joinUrl() != null) meeting.setConnectJoinUrl(data.joinUrl());
        if (data.status() != null) meeting.setConnectStatus(data.status());
        if (data.version() != null) meeting.setConnectVersion(data.version());
        if (data.externalMeetingRef() != null) meeting.setConnectExternalRef(data.externalMeetingRef());
        if ("cancelled".equalsIgnoreCase(nz(data.status())) && meeting.getStatus() != MeetingStatus.CANCELLED) {
            meeting.setStatus(MeetingStatus.CANCELLED);
        }
    }

    private CreateMeetingRequest toCreateRequest(Meeting meeting, UUID actorUserId) {
        return new CreateMeetingRequest(
                meeting.getConnectExternalRef(),
                actorUserId.toString(),
                nz(meeting.getSubject()),
                meeting.getDescription(),
                meeting.getStartTime() == null ? null : meeting.getStartTime().toString(),
                durationMin(meeting),
                properties.getDefaultTimezone(),
                true,
                false);
    }

    private Integer durationMin(Meeting meeting) {
        if (meeting.getStartTime() == null || meeting.getEndTime() == null) return null;
        long minutes = Duration.between(meeting.getStartTime(), meeting.getEndTime()).toMinutes();
        if (minutes < 1) return 1;
        if (minutes > 1440) return 1440;
        return (int) minutes;
    }

    private Meeting requireMeeting(UUID meetingId, UUID tenantId) {
        return meetingRepository.findByIdAndTenantIdAndDeletedFalse(meetingId, tenantId)
                .orElseThrow(() -> new NotFoundException("Meeting not found"));
    }

    private boolean isVersionConflict(ConnectApiException ex) {
        return ex.getStatus() == 409 && "MEETING_VERSION_CONFLICT".equals(ex.getConnectCode());
    }

    private static String nz(String value) { return value == null ? "" : value; }
    private static String clip(String value) {
        if (value == null) return null;
        return value.length() > 1024 ? value.substring(0, 1024) : value;
    }
}

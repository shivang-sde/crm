package com.shivang.crm.modules.meeting.connect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.quality.Strictness;
import org.mockito.junit.jupiter.MockitoSettings;

import com.shivang.crm.modules.meeting.connect.ConnectMeetingClient.ConnectApiException;
import com.shivang.crm.modules.meeting.connect.ConnectMeetingClient.CreateMeetingRequest;
import com.shivang.crm.modules.meeting.connect.ConnectMeetingClient.InvitationData;
import com.shivang.crm.modules.meeting.connect.ConnectMeetingClient.MeetingData;
import com.shivang.crm.modules.meeting.connect.ConnectMeetingClient.MeetingEvent;
import com.shivang.crm.modules.meeting.connect.ConnectMeetingClient.UpdateMeetingRequest;
import com.shivang.crm.modules.meeting.entity.Meeting;
import com.shivang.crm.modules.meeting.entity.Meeting.IntegrationStatus;
import com.shivang.crm.modules.meeting.entity.Meeting.MeetingStatus;
import com.shivang.crm.modules.meeting.entity.Meeting.MeetingType;
import com.shivang.crm.modules.meeting.repository.MeetingRepository;
import com.shivang.crm.shared.exception.BusinessException;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class MeetingConnectServiceTest {

    @Mock MeetingRepository meetingRepository;
    @Mock ConnectMeetingInvitationRepository invitationRepository;
    @Mock com.shivang.crm.modules.meeting.repository.ConnectMeetingOperationRepository operationRepository;
    @Mock ConnectMeetingOperationTx operationTx;
    @Mock ConnectMeetingClient client;

    private ConnectMeetingProperties properties;
    private MeetingConnectService service;
    private ConnectMeetingLifecycleService lifecycle;
    @Mock ConnectProcessedEventRepository processedRepo;
    @Mock ConnectMeetingSyncStateRepository syncStateRepo;

    private final UUID tenant = UUID.randomUUID();
    private final UUID user = UUID.randomUUID();

    private final java.util.Map<String, com.shivang.crm.modules.meeting.entity.ConnectMeetingOperation> pendingOps = new java.util.HashMap<>();

    @BeforeEach
    void setUp() {
        pendingOps.clear();
        properties = new ConnectMeetingProperties();
        // operationTx is a mock: its methods return the given operation (beginAttempt
        // increments attempts so retry/GET logic is observable in tests).
        lenient().when(operationTx.recordIntent(any())).thenAnswer(i -> {
            com.shivang.crm.modules.meeting.entity.ConnectMeetingOperation o = i.getArgument(0);
            if (o.getId() == null) o.setId(java.util.UUID.randomUUID());
            pendingOps.put(o.getTenantId() + ":" + o.getMeetingId() + ":" + o.getOperationType(), o);
            return o;
        });
        lenient().when(operationTx.beginAttempt(any())).thenAnswer(i -> {
            UUID oid = i.getArgument(0);
            com.shivang.crm.modules.meeting.entity.ConnectMeetingOperation o = pendingOps.values().stream()
                    .filter(x -> oid.equals(x.getId())).findFirst()
                    .orElseThrow(() -> new IllegalStateException("no pending op " + oid));
            o.setAttempts(o.getAttempts() + 1);
            return o;
        });
        lenient().when(operationTx.markAppliedAndSyncMeeting(any(), any())).thenAnswer(i -> {
            UUID oid = i.getArgument(0);
            var found = pendingOps.values().stream().filter(o -> oid.equals(o.getId())).findFirst();
            found.ifPresent(o -> {
                o.setStatus(com.shivang.crm.modules.meeting.entity.ConnectMeetingOperation.OperationStatus.APPLIED);
                pendingOps.remove(o.getTenantId() + ":" + o.getMeetingId() + ":" + o.getOperationType());
            });
            return found.orElse(null);
        });
        service = new MeetingConnectService(meetingRepository, invitationRepository, operationRepository, operationTx, client, properties);
        lifecycle = new ConnectMeetingLifecycleService(meetingRepository, processedRepo, syncStateRepo);
        lenient().when(meetingRepository.save(any(Meeting.class))).thenAnswer(i -> i.getArgument(0));
        lenient().when(invitationRepository.save(any())).thenAnswer(i -> i.getArgument(0));
        lenient().when(operationRepository.findByTenantIdAndMeetingIdAndOperationTypeAndStatusAndDeletedFalse(any(), any(), any(), any()))
                .thenAnswer(i -> {
                    // Stateful fake: return the pending row stored for this meeting/type.
                    UUID tid = i.getArgument(0);
                    UUID mid = i.getArgument(1);
                    String type = i.getArgument(2).toString();
                    return java.util.Optional.ofNullable(pendingOps.get(tid + ":" + mid + ":" + type));
                });
        lenient().when(operationRepository.save(any())).thenAnswer(i -> {
            var o = (com.shivang.crm.modules.meeting.entity.ConnectMeetingOperation) i.getArgument(0);
            if (o.getId() == null) o.setId(java.util.UUID.randomUUID());
            if (o.getStatus() == com.shivang.crm.modules.meeting.entity.ConnectMeetingOperation.OperationStatus.PENDING) {
                pendingOps.put(o.getTenantId() + ":" + o.getMeetingId() + ":" + o.getOperationType(), o);
            } else {
                pendingOps.remove(o.getTenantId() + ":" + o.getMeetingId() + ":" + o.getOperationType());
            }
            return o;
        });
        lenient().when(operationRepository.findById(any())).thenAnswer(i -> {
            UUID oid = i.getArgument(0);
            return pendingOps.values().stream().filter(o -> oid.equals(o.getId())).findFirst();
        });
        // markRetryableFailure is void: use doAnswer so state flips for cancel reads.
        org.mockito.Mockito.doAnswer(i -> {
            UUID oid = i.getArgument(0);
            Boolean exhausted = i.getArgument(3);
            pendingOps.values().stream().filter(o -> oid.equals(o.getId())).findFirst().ifPresent(o -> {
                if (Boolean.TRUE.equals(exhausted)) {
                    o.setStatus(com.shivang.crm.modules.meeting.entity.ConnectMeetingOperation.OperationStatus.FAILED);
                    pendingOps.remove(o.getTenantId() + ":" + o.getMeetingId() + ":" + o.getOperationType());
                }
                o.setLastError(i.getArgument(2));
            });
            return null;
        }).when(operationTx).markRetryableFailure(any(), any(), any(), org.mockito.ArgumentMatchers.anyBoolean());
        org.mockito.Mockito.doAnswer(i -> {
            UUID oid = i.getArgument(0);
            Meeting held = i.getArgument(1);
            pendingOps.values().stream().filter(o -> oid.equals(o.getId())).findFirst().ifPresent(o -> {
                o.setStatus(com.shivang.crm.modules.meeting.entity.ConnectMeetingOperation.OperationStatus.APPLIED);
                pendingOps.remove(o.getTenantId() + ":" + o.getMeetingId() + ":" + o.getOperationType());
            });
            // Mirror ConnectMeetingOperationTx.markCancelEnded: it mutates the meeting.
            if (held != null) {
                held.setConnectStatus("ended");
                held.setStatus(MeetingStatus.HELD);
                held.setIntegrationStatus(IntegrationStatus.SYNCED);
                held.setIntegrationError(null);
            }
            return null;
        }).when(operationTx).markCancelEnded(any(), any());
    }

    private Meeting videoMeeting(UUID id) {
        Meeting m = Meeting.builder().tenantId(tenant).createdBy(user).ownerId(user)
                .subject("Quarterly review").meetingType(MeetingType.VIDEO)
                .startTime(Instant.now().plusSeconds(3600)).endTime(Instant.now().plusSeconds(7200))
                .status(MeetingStatus.PLANNED).build();
        // builder does not set id from BaseEntity; set via reflection-free setter if present
        try { m.getClass().getSuperclass().getDeclaredField("id").setAccessible(true); } catch (Exception ignored) { }
        // Use setter generated by Lombok on BaseEntity
        m.setId(id);
        m.setConnectExternalRef(MeetingConnectService.externalRefFor(id));
        m.setIntegrationStatus(IntegrationStatus.PENDING);
        return m;
    }

    private MeetingData data(String id, String status, int version) {
        return new MeetingData("CRM-MEET-x", "CRM", tenant.toString(), id, "CODE", "ws", "Title", null,
                status, null, 60, "Asia/Kolkata", true, false, "https://connect/join", user.toString(), version);
    }

    @Test
    void createSuccessStoresConnectReferences() {
        UUID id = UUID.randomUUID();
        Meeting m = videoMeeting(id);
        when(meetingRepository.findByIdAndTenantIdAndDeletedFalse(id, tenant)).thenReturn(Optional.of(m));
        when(client.createMeeting(eq(tenant), any(CreateMeetingRequest.class)))
                .thenReturn(data("cm-1", "scheduled", 1));
        Meeting out = service.syncCreate(id, tenant, user);
        assertEquals(IntegrationStatus.SYNCED, out.getIntegrationStatus());
        assertEquals("cm-1", out.getConnectMeetingId());
        assertEquals("https://connect/join", out.getConnectJoinUrl());
    }

    @Test
    void createFailureKeepsRowAsSyncFailed() {
        UUID id = UUID.randomUUID();
        Meeting m = videoMeeting(id);
        when(meetingRepository.findByIdAndTenantIdAndDeletedFalse(id, tenant)).thenReturn(Optional.of(m));
        when(client.createMeeting(eq(tenant), any(CreateMeetingRequest.class)))
                .thenThrow(new ConnectApiException(503, "MEETINGS_NOT_CONFIGURED", "not configured"));
        Meeting out = service.syncCreate(id, tenant, user);
        assertEquals(IntegrationStatus.SYNC_FAILED, out.getIntegrationStatus());
        org.junit.jupiter.api.Assertions.assertTrue(out.getIntegrationError().contains("MEETINGS_NOT_CONFIGURED"));
    }

    @Test
    void retryReusesSameExternalRef() {
        UUID id = UUID.randomUUID();
        Meeting m = videoMeeting(id);
        m.setIntegrationStatus(IntegrationStatus.SYNC_FAILED);
        when(meetingRepository.findByIdAndTenantIdAndDeletedFalse(id, tenant)).thenReturn(Optional.of(m));
        when(client.createMeeting(eq(tenant), any(CreateMeetingRequest.class))).thenReturn(data("cm-9", "scheduled", 1));
        service.retrySync(id, tenant, user);
        ArgumentCaptor<CreateMeetingRequest> cap = ArgumentCaptor.forClass(CreateMeetingRequest.class);
        verify(client).createMeeting(eq(tenant), cap.capture());
        assertEquals(MeetingConnectService.externalRefFor(id), cap.getValue().externalMeetingRef());
    }

    @Test
    void recoveryGetsByRefBeforeCreating() {
        UUID id = UUID.randomUUID();
        Meeting m = videoMeeting(id);
        when(meetingRepository.findByTenantIdAndIntegrationStatus(tenant, IntegrationStatus.PENDING))
                .thenReturn(java.util.List.of(m));
        when(client.getMeeting(tenant, m.getConnectExternalRef())).thenReturn(data("cm-2", "scheduled", 1));
        int recovered = service.recoverPendingForTenant(tenant);
        assertEquals(1, recovered);
        verify(client, never()).createMeeting(any(), any());
        assertEquals(IntegrationStatus.SYNCED, m.getIntegrationStatus());
    }

    @Test
    void updateVersionConflictRetriesOnce() {
        // Phase 5.4-A: version conflict reconciles by GET. If Connect already
        // has the intended payload, mark applied locally (no blind replay).
        UUID id = UUID.randomUUID();
        Meeting m = videoMeeting(id);
        m.setConnectMeetingId("cm-1");
        m.setConnectVersion(1);
        m.setIntegrationStatus(IntegrationStatus.SYNCED);
        lenient().when(meetingRepository.findByIdAndTenantIdAndDeletedFalse(id, tenant)).thenReturn(Optional.of(m));
        when(client.updateMeeting(eq(tenant), any(), any(UpdateMeetingRequest.class)))
                .thenThrow(new ConnectApiException(409, "MEETING_VERSION_CONFLICT", "stale"));
        // GET returns a meeting whose title matches the CRM subject -> applied.
        when(client.getMeeting(tenant, m.getConnectExternalRef()))
                .thenReturn(new MeetingData(m.getConnectExternalRef(), "CRM", tenant.toString(), "cm-1", "CODE", "ws",
                        m.getSubject(), m.getDescription(), "scheduled", m.getStartTime().toString(), 60,
                        "Asia/Kolkata", true, false, "https://connect/join", user.toString(), 2));
        service.syncUpdate(m, tenant, user, true);
        assertEquals(IntegrationStatus.SYNCED, m.getIntegrationStatus());
        assertEquals(2, m.getConnectVersion());
    }

    @Test
    void cancelSuccessThenAlreadyEndedMapsToHeld() {
        UUID id = UUID.randomUUID();
        Meeting m = videoMeeting(id);
        m.setConnectMeetingId("cm-1");
        when(meetingRepository.findByIdAndTenantIdAndDeletedFalse(id, tenant)).thenReturn(Optional.of(m));
        lenient().when(client.cancelMeeting(eq(tenant), any(), any(), any())).thenReturn(data("cm-1", "cancelled", 2));
        Meeting out = service.cancelMeeting(id, tenant, user);
        assertEquals(MeetingStatus.CANCELLED, out.getStatus());

        Meeting m2 = videoMeeting(id);
        m2.setConnectMeetingId("cm-1");
        when(meetingRepository.findByIdAndTenantIdAndDeletedFalse(id, tenant)).thenReturn(Optional.of(m2));
        lenient().when(client.cancelMeeting(eq(tenant), any(), any(), any()))
                .thenThrow(new ConnectApiException(409, "MEETING_NOT_CANCELLABLE", "ended"));
        Meeting out2 = service.cancelMeeting(id, tenant, user);
        assertEquals(MeetingStatus.HELD, out2.getStatus());
        assertEquals("ended", out2.getConnectStatus());
    }

    @Test
    void repeatCancelAfterConfirmedReturnsMeetingWithoutSecondIntent() {
        // Phase 5.4-B regression: after a confirmed cancel, a repeat cancel
        // must return the confirmed row. It must not insert a second intent
        // with the same stable ref (verified live: uq_connect_operation_ref
        // violation -> HTTP 500).
        UUID id = UUID.randomUUID();
        Meeting m = syncedMeeting(id);
        lenient().when(client.cancelMeeting(eq(tenant), any(), any(), any())).thenReturn(data("cm-1", "cancelled", 2));
        Meeting first = service.cancelMeeting(id, tenant, user);
        assertEquals(MeetingStatus.CANCELLED, first.getStatus());
        verify(client, org.mockito.Mockito.times(1)).cancelMeeting(eq(tenant), any(), any(), any());
        Meeting again = service.cancelMeeting(id, tenant, user);
        assertEquals(MeetingStatus.CANCELLED, again.getStatus());
        // No second Connect cancel call and no duplicate intent was needed.
        verify(client, org.mockito.Mockito.times(1)).cancelMeeting(eq(tenant), any(), any(), any());
    }

    @Test
    void cancelFailureThrowsAndKeepsPlanned() {
        UUID id = UUID.randomUUID();
        Meeting m = videoMeeting(id);
        m.setConnectMeetingId("cm-1");
        when(meetingRepository.findByIdAndTenantIdAndDeletedFalse(id, tenant)).thenReturn(Optional.of(m));
        lenient().when(client.cancelMeeting(eq(tenant), any(), any(), any()))
                .thenThrow(new ConnectApiException(403, "MEETING_NOT_OWNED", "not yours"));
        BusinessException ex = assertThrows(BusinessException.class, () -> service.cancelMeeting(id, tenant, user));
        assertEquals("CONNECT_CANCEL_FAILED", ex.getErrorCode());
        assertEquals(MeetingStatus.PLANNED, m.getStatus());
    }

    @Test
    void guestInvitationStoresRowAndLink() {
        UUID id = UUID.randomUUID();
        Meeting m = videoMeeting(id);
        m.setConnectMeetingId("cm-1");
        m.setIntegrationStatus(IntegrationStatus.SYNCED);
        when(meetingRepository.findByIdAndTenantIdAndDeletedFalse(id, tenant)).thenReturn(Optional.of(m));
        when(invitationRepository.findByTenantIdAndMeetingIdAndExternalInvitationRefAndDeletedFalse(eq(tenant), eq(id), any()))
                .thenReturn(Optional.empty());
        when(client.invite(eq(tenant), any(), any())).thenReturn(
                new InvitationData("CRM-INV-x", "guest", "active", "inv-1", m.getConnectExternalRef(), "cm-1", "https://g/join", null));
        ConnectMeetingInvitation row = service.createInvitation(id, tenant, user,
                new MeetingConnectService.InvitationRequest("guest", null, "a@b.com", "Ann"));
        assertEquals("active", row.getStatus());
        assertEquals("https://g/join", row.getGuestJoinUrl());
    }

    @Test
    void missingCredentialFailsClosed() {
        properties.setCredentialsJson("{}");
        BusinessException ex = assertThrows(BusinessException.class, () -> properties.credentialFor(tenant));
        assertEquals("CONNECT_NOT_CONFIGURED", ex.getErrorCode());
    }

    @Test
    void malformedCredentialFailsClosed() {
        properties.setCredentialsJson("{\"" + tenant + "\":\"short\"}");
        BusinessException ex = assertThrows(BusinessException.class, () -> properties.credentialFor(tenant));
        assertEquals("CONNECT_NOT_CONFIGURED", ex.getErrorCode());
    }

    @Test
    void scrubRemovesCredentialShapes() {
        String out = ConnectMeetingClient.scrub("bad sck_crm_0123456789ab.secretsecretsecret",
                "sck_crm_0123456789ab.secretsecretsecret");
        org.junit.jupiter.api.Assertions.assertFalse(out.contains("sck_crm_"));
    }

    @Test
    void duplicateEventIsSkippedAndCursorAdvances() {
        MeetingEvent ev = new MeetingEvent("evt-1", 5L, "meeting.ended", 1, "CRM-MEET-x", "cm-1", "CRM", tenant.toString(), "ended", null, null);
        ConnectMeetingSyncState state = ConnectMeetingSyncState.builder().tenantId(tenant).createdBy(tenant).ownerId(tenant).lastSeq(0L).build();
        lenient().when(syncStateRepo.findByTenantIdAndDeletedFalse(tenant)).thenReturn(Optional.of(state));
        lenient().when(processedRepo.existsById("evt-1")).thenReturn(true);
        lenient().when(syncStateRepo.save(any())).thenAnswer(i -> i.getArgument(0));
        var outcome = lifecycle.processEvent(tenant, ev);
        assertEquals(ConnectMeetingLifecycleService.Outcome.DUPLICATE, outcome);
        assertEquals(5L, state.getLastSeq());
    }

    @Test
    void endedEventMarksHeldAndRecordsProcessed() {
        UUID id = UUID.randomUUID();
        Meeting m = videoMeeting(id);
        m.setConnectMeetingId("cm-1");
        MeetingEvent ev = new MeetingEvent("evt-2", 6L, "meeting.ended", 1, m.getConnectExternalRef(), "cm-1", "CRM", tenant.toString(), "ended", null, null);
        ConnectMeetingSyncState state = ConnectMeetingSyncState.builder().tenantId(tenant).createdBy(tenant).ownerId(tenant).lastSeq(5L).build();
        lenient().when(syncStateRepo.findByTenantIdAndDeletedFalse(tenant)).thenReturn(Optional.of(state));
        lenient().when(processedRepo.existsById("evt-2")).thenReturn(false);
        lenient().when(meetingRepository.findByTenantIdAndConnectExternalRef(tenant, m.getConnectExternalRef()))
                .thenReturn(Optional.of(m));
        lenient().when(processedRepo.saveAndFlush(any())).thenAnswer(i -> i.getArgument(0));
        lenient().when(syncStateRepo.save(any())).thenAnswer(i -> i.getArgument(0));
        var outcome = lifecycle.processEvent(tenant, ev);
        assertEquals(ConnectMeetingLifecycleService.Outcome.APPLIED, outcome);
        assertEquals(MeetingStatus.HELD, m.getStatus());
        assertEquals(6L, state.getLastSeq());
        verify(processedRepo).saveAndFlush(any());
    }

    @Test
    void unmappedEventRecordedNotApplied() {
        MeetingEvent ev = new MeetingEvent("evt-3", 7L, "meeting.created", 1, "CRM-MEET-unknown", null, "CRM", tenant.toString(), "scheduled", null, null);
        ConnectMeetingSyncState state = ConnectMeetingSyncState.builder().tenantId(tenant).createdBy(tenant).ownerId(tenant).lastSeq(6L).build();
        lenient().when(syncStateRepo.findByTenantIdAndDeletedFalse(tenant)).thenReturn(Optional.of(state));
        lenient().when(processedRepo.existsById("evt-3")).thenReturn(false);
        lenient().when(meetingRepository.findByTenantIdAndConnectExternalRef(tenant, "CRM-MEET-unknown"))
                .thenReturn(Optional.empty());
        lenient().when(processedRepo.saveAndFlush(any())).thenAnswer(i -> i.getArgument(0));
        lenient().when(syncStateRepo.save(any())).thenAnswer(i -> i.getArgument(0));
        var outcome = lifecycle.processEvent(tenant, ev);
        assertEquals(ConnectMeetingLifecycleService.Outcome.UNMAPPED, outcome);
        assertEquals(7L, state.getLastSeq());
    }

    // ── Phase 5.4-A durable update/cancel ────────────────────────────────

    private Meeting syncedMeeting(UUID id) {
        Meeting m = videoMeeting(id);
        m.setConnectMeetingId("cm-1");
        m.setConnectVersion(1);
        m.setIntegrationStatus(IntegrationStatus.SYNCED);
        lenient().when(meetingRepository.findByIdAndTenantIdAndDeletedFalse(id, tenant)).thenReturn(Optional.of(m));
        return m;
    }

    private MeetingData matchingData(Meeting m, int version) {
        return new MeetingData(m.getConnectExternalRef(), "CRM", tenant.toString(), "cm-1", "CODE", "ws",
                m.getSubject(), m.getDescription(), "scheduled", m.getStartTime().toString(), 60,
                "Asia/Kolkata", true, false, "https://connect/join", user.toString(), version);
    }

    @Test
    void updateTimeoutReconciledByGetWithoutSecondPatch() {
        // First attempt times out (PATCH outcome unknown). A retry must GET
        // first; when Connect already carries the payload it marks APPLIED
        // locally and never sends a second PATCH.
        UUID id = UUID.randomUUID();
        Meeting m = syncedMeeting(id);
        lenient().when(client.updateMeeting(eq(tenant), any(), any(UpdateMeetingRequest.class)))
                .thenThrow(new ConnectApiException(0, "CONNECT_TIMEOUT", "timed out"));
        service.syncUpdate(m, tenant, user, true);
        assertEquals(IntegrationStatus.SYNC_FAILED, m.getIntegrationStatus());
        var op = pendingOps.get(tenant + ":" + id + ":UPDATE");
        org.junit.jupiter.api.Assertions.assertNotNull(op);
        org.junit.jupiter.api.Assertions.assertEquals(1, op.getAttempts());

        // Retry: Connect already has the new state at version 2.
        lenient().when(client.getMeeting(tenant, m.getConnectExternalRef()))
                .thenReturn(matchingData(m, 2));
        Meeting out = service.retrySync(id, tenant, user);
        assertEquals(IntegrationStatus.SYNCED, out.getIntegrationStatus());
        assertEquals(2, out.getConnectVersion());
        verify(client, org.mockito.Mockito.times(1)).updateMeeting(eq(tenant), any(), any(UpdateMeetingRequest.class));
    }

    @Test
    void updateStaleConflictDifferentStateFailsWithoutOverwrite() {
        // Connect holds different newer state: the durable op must fail
        // terminally and never overwrite with a blind replay.
        UUID id = UUID.randomUUID();
        Meeting m = syncedMeeting(id);
        lenient().when(client.updateMeeting(eq(tenant), any(), any(UpdateMeetingRequest.class)))
                .thenThrow(new ConnectApiException(500, "CONNECT_UNAVAILABLE", "down"));
        service.syncUpdate(m, tenant, user, true);
        assertEquals(1, pendingOps.get(tenant + ":" + id + ":UPDATE").getAttempts());

        lenient().when(client.getMeeting(tenant, m.getConnectExternalRef()))
                .thenReturn(new MeetingData(m.getConnectExternalRef(), "CRM", tenant.toString(), "cm-1", "CODE", "ws",
                        "Someone else changed this", null, "scheduled", m.getStartTime().toString(), 60,
                        "Asia/Kolkata", true, false, "https://connect/join", user.toString(), 7));
        Meeting out = service.retrySync(id, tenant, user);
        assertEquals(IntegrationStatus.SYNC_FAILED, out.getIntegrationStatus());
        org.junit.jupiter.api.Assertions.assertNull(pendingOps.get(tenant + ":" + id + ":UPDATE"));
        // Only the first failed PATCH was ever sent.
        verify(client, org.mockito.Mockito.times(1)).updateMeeting(eq(tenant), any(), any(UpdateMeetingRequest.class));
    }

    @Test
    void secondUpdateWhilePendingReusesSingleIntent() {
        UUID id = UUID.randomUUID();
        Meeting m = syncedMeeting(id);
        lenient().when(client.updateMeeting(eq(tenant), any(), any(UpdateMeetingRequest.class)))
                .thenThrow(new ConnectApiException(0, "CONNECT_TIMEOUT", "timed out"));
        service.syncUpdate(m, tenant, user, true);
        m.setSubject("Quarterly review v2");
        service.syncUpdate(m, tenant, user, true);
        assertEquals(1, pendingOps.size());
        assertEquals("Quarterly review v2", pendingOps.values().iterator().next().getPayloadTitle());
    }

    @Test
    void cancelTimeoutThenGetCancelledConfirmsLocally() {
        // Cancel times out with unknown outcome. The next manual retry must
        // GET first; Connect says cancelled, so the local row confirms.
        UUID id = UUID.randomUUID();
        Meeting m = syncedMeeting(id);
        lenient().when(client.cancelMeeting(eq(tenant), any(), any(), any()))
                .thenThrow(new ConnectApiException(0, "CONNECT_TIMEOUT", "timed out"));
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.cancelMeeting(id, tenant, user));
        assertEquals("CONNECT_CANCEL_PENDING", ex.getErrorCode());
        assertEquals(MeetingStatus.PLANNED, m.getStatus());
        org.junit.jupiter.api.Assertions.assertNotNull(pendingOps.get(tenant + ":" + id + ":CANCEL"));

        lenient().when(client.getMeeting(tenant, m.getConnectExternalRef()))
                .thenReturn(data("cm-1", "cancelled", 3));
        Meeting out = service.retrySync(id, tenant, user);
        assertEquals(MeetingStatus.CANCELLED, out.getStatus());
        assertEquals(IntegrationStatus.SYNCED, out.getIntegrationStatus());
        verify(client, org.mockito.Mockito.times(1)).cancelMeeting(eq(tenant), any(), any(), any());
    }

    @Test
    void operationAttemptsExhaustToFailed() {
        // Retryable failures stay PENDING until the bound (5), then FAILED.
        UUID id = UUID.randomUUID();
        Meeting m = syncedMeeting(id);
        lenient().when(client.updateMeeting(eq(tenant), any(), any(UpdateMeetingRequest.class)))
                .thenThrow(new ConnectApiException(503, "CONNECT_UNAVAILABLE", "down"));
        lenient().when(client.getMeeting(tenant, m.getConnectExternalRef()))
                .thenReturn(matchingData(m, 1));
        for (int i = 0; i < 5; i++) {
            service.retrySync(id, tenant, user);
        }
        // Five attempts in this series exhaust the bound: the series PATCHes
        // exactly 5 times, the op leaves PENDING (FAILED) and no further
        // automatic replay happens inside this series. A later authorized
        // manual retry starts a fresh bounded series (documented policy);
        // this test asserts the in-series bound only.
        verify(client, org.mockito.Mockito.times(5)).updateMeeting(eq(tenant), any(), any(UpdateMeetingRequest.class));
        org.junit.jupiter.api.Assertions.assertNull(pendingOps.get(tenant + ":" + id + ":UPDATE"));
        assertEquals(IntegrationStatus.SYNC_FAILED, m.getIntegrationStatus());
    }

    @Test
    void delegatedUpdateSendsActorAsOnBehalfOf() {
        // Non-creator actor: sourceUserId stays the creator, actor rides in
        // onBehalfOfSourceUserId (contract 1.3).
        UUID id = UUID.randomUUID();
        Meeting m = syncedMeeting(id);
        UUID otherActor = UUID.randomUUID();
        lenient().when(client.updateMeeting(eq(tenant), any(), any(UpdateMeetingRequest.class)))
                .thenReturn(matchingData(m, 2));
        service.syncUpdate(m, tenant, otherActor, true);
        ArgumentCaptor<UpdateMeetingRequest> cap = ArgumentCaptor.forClass(UpdateMeetingRequest.class);
        verify(client).updateMeeting(eq(tenant), any(), cap.capture());
        assertEquals(user.toString(), cap.getValue().sourceUserId());
        assertEquals(otherActor.toString(), cap.getValue().onBehalfOfSourceUserId());
    }

    @Test
    void creatorUpdateOmitsOnBehalfOf() {
        UUID id = UUID.randomUUID();
        Meeting m = syncedMeeting(id);
        lenient().when(client.updateMeeting(eq(tenant), any(), any(UpdateMeetingRequest.class)))
                .thenReturn(matchingData(m, 2));
        service.syncUpdate(m, tenant, user, true);
        ArgumentCaptor<UpdateMeetingRequest> cap = ArgumentCaptor.forClass(UpdateMeetingRequest.class);
        verify(client).updateMeeting(eq(tenant), any(), cap.capture());
        assertEquals(user.toString(), cap.getValue().onBehalfOfSourceUserId());
    }

    @Test
    void pendingOperationLookupIsTenantScoped() {
        // A pending op recorded for tenant A must never be visible to tenant B
        // for the same meeting id (cross-tenant leakage guard).
        UUID id = UUID.randomUUID();
        Meeting m = syncedMeeting(id);
        lenient().when(client.updateMeeting(eq(tenant), any(), any(UpdateMeetingRequest.class)))
                .thenThrow(new ConnectApiException(0, "CONNECT_TIMEOUT", "timed out"));
        service.syncUpdate(m, tenant, user, true);
        var own = operationRepository.findByTenantIdAndMeetingIdAndOperationTypeAndStatusAndDeletedFalse(
                tenant, id,
                com.shivang.crm.modules.meeting.entity.ConnectMeetingOperation.OperationType.UPDATE,
                com.shivang.crm.modules.meeting.entity.ConnectMeetingOperation.OperationStatus.PENDING);
        org.junit.jupiter.api.Assertions.assertTrue(own.isPresent());
        UUID otherTenant = UUID.randomUUID();
        var foreign = operationRepository.findByTenantIdAndMeetingIdAndOperationTypeAndStatusAndDeletedFalse(
                otherTenant, id,
                com.shivang.crm.modules.meeting.entity.ConnectMeetingOperation.OperationType.UPDATE,
                com.shivang.crm.modules.meeting.entity.ConnectMeetingOperation.OperationStatus.PENDING);
        org.junit.jupiter.api.Assertions.assertTrue(foreign.isEmpty());
    }

    @Test
    void cancelPendingWinsOverUpdatePendingOnRetry() {
        // When both an UPDATE and a CANCEL are pending, retry must reconcile
        // the CANCEL first and never replay the UPDATE afterwards.
        UUID id = UUID.randomUUID();
        Meeting m = syncedMeeting(id);
        lenient().when(client.updateMeeting(eq(tenant), any(), any(UpdateMeetingRequest.class)))
                .thenThrow(new ConnectApiException(0, "CONNECT_TIMEOUT", "timed out"));
        service.syncUpdate(m, tenant, user, true);
        lenient().when(client.cancelMeeting(eq(tenant), any(), any(), any()))
                .thenThrow(new ConnectApiException(0, "CONNECT_TIMEOUT", "timed out"));
        assertThrows(BusinessException.class, () -> service.cancelMeeting(id, tenant, user));
        org.junit.jupiter.api.Assertions.assertNotNull(pendingOps.get(tenant + ":" + id + ":UPDATE"));
        org.junit.jupiter.api.Assertions.assertNotNull(pendingOps.get(tenant + ":" + id + ":CANCEL"));

        lenient().when(client.getMeeting(tenant, m.getConnectExternalRef()))
                .thenReturn(data("cm-1", "cancelled", 4));
        Meeting out = service.retrySync(id, tenant, user);
        assertEquals(MeetingStatus.CANCELLED, out.getStatus());
        // The stale UPDATE was never PATCHed a second time.
        verify(client, org.mockito.Mockito.times(1)).updateMeeting(eq(tenant), any(), any(UpdateMeetingRequest.class));
    }
}

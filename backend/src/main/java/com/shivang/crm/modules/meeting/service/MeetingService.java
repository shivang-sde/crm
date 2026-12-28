package com.shivang.crm.modules.meeting.service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.shivang.crm.modules.auth.security.TenantContext;
import com.shivang.crm.modules.meeting.connect.ConnectMeetingInvitation;
import com.shivang.crm.modules.meeting.connect.MeetingConnectService;
import com.shivang.crm.modules.meeting.dto.MeetingCreateRequest;
import com.shivang.crm.modules.meeting.dto.MeetingResponse;
import com.shivang.crm.modules.meeting.dto.MeetingUpdateRequest;
import com.shivang.crm.modules.meeting.entity.Meeting;
import com.shivang.crm.modules.meeting.repository.MeetingRepository;
import com.shivang.crm.modules.meeting.repository.MeetingSpecifications;
import com.shivang.crm.modules.reminder.entity.ReminderSourceType;
import com.shivang.crm.modules.reminder.service.ReminderPlanningService;
import com.shivang.crm.modules.recurrence.service.RecurrenceScheduleService;
import com.shivang.crm.modules.rbac.service.PermissionEvaluatorService;
import com.shivang.crm.shared.enums.OwnershipScope;
import com.shivang.crm.shared.event.CanonicalCrmEvent;
import com.shivang.crm.shared.event.CanonicalCrmEventPublisher;
import com.shivang.crm.shared.exception.NotFoundException;
import com.shivang.crm.shared.exception.PermissionDeniedException;
import com.shivang.crm.shared.service.EntityResolverService;
import com.shivang.crm.shared.sort.ListSorting;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Transactional
@Slf4j
public class MeetingService {

    private static final java.util.Set<String> SORTABLE_FIELDS = ListSorting.sortable(
            "subject", "meetingType", "startTime", "endTime", "status", "location");

    private final MeetingRepository meetingRepository;
    private final PermissionEvaluatorService permissionEvaluatorService;
    private final com.shivang.crm.modules.rbac.service.RecordScopeGuard recordScopeGuard;
    private final EntityResolverService entityResolverService;
    private final ReminderPlanningService reminderPlanningService;
    private final RecurrenceScheduleService recurrenceScheduleService;
    private final CanonicalCrmEventPublisher canonicalCrmEventPublisher;
    private final MeetingConnectService meetingConnectService;

    private final TenantContext tenantContext;

    public MeetingResponse createMeeting(UUID tenantId, UUID userId, MeetingCreateRequest request) {
        // Validate permissions
        if (!permissionEvaluatorService.hasPermission(tenantId, userId, "meeting:write")) {
            throw new PermissionDeniedException("No permission to create meetings");
        }

        // Validate linked entity if provided
        if (request.getEntityType() != null && request.getEntityId() != null) {
            entityResolverService.validateEntityExists(
                    request.getEntityType(),
                    request.getEntityId(),
                    tenantId
            );
        }

        // Validate assignee if provided
        if (request.getAssignedTo() != null) {
            entityResolverService.resolveUserName(request.getAssignedTo());
        }

        Meeting meeting = Meeting.builder()
                .tenantId(tenantId)
                .createdBy(userId)
                .ownerId(userId)
                .subject(request.getSubject())
                .description(request.getDescription())
                .agenda(request.getAgenda())
                .location(request.getLocation())
                .meetingType(request.getMeetingType())
                .startTime(request.getStartTime())
                .endTime(request.getEndTime())
                .attendees(request.getAttendees())
                .assignedTo(request.getAssignedTo())
                .status(Meeting.MeetingStatus.PLANNED)
                .entityType(request.getEntityType())
                .entityId(request.getEntityId())
                .remindAt(request.getRemindAt())
                .recurrence(request.getRecurrence())
                .customData(request.getCustomData())
                .build();

        Meeting savedMeeting = meetingRepository.save(meeting);
        boolean isVideo = savedMeeting.getMeetingType() == Meeting.MeetingType.VIDEO;
        if (isVideo) {
            // Ref and PENDING must commit before the Connect call, so a crash
            // after this save can be recovered by the same ref.
            savedMeeting.setConnectExternalRef(MeetingConnectService.externalRefFor(savedMeeting.getId()));
            savedMeeting.setIntegrationStatus(Meeting.IntegrationStatus.PENDING);
            savedMeeting = meetingRepository.save(savedMeeting);
        }
        if (savedMeeting.getRecurrence() != null) {
            recurrenceScheduleService.upsertSchedule(
                    tenantId,
                    ReminderSourceType.MEETING,
                    savedMeeting.getId(),
                    savedMeeting.getStartTime(),
                    savedMeeting.getRemindAt(),
                    savedMeeting.getRecurrence(),
                    null
            );
        }
        reminderPlanningService.planForMeeting(savedMeeting);
        log.info("Created meeting {} for tenant {}", savedMeeting.getId(), tenantId);

        Map<String, Object> eventMetadata = new HashMap<>();
        eventMetadata.put("source", "MANUAL");
        eventMetadata.put("actorId", userId.toString());
        eventMetadata.put("actorType", "USER");
        canonicalCrmEventPublisher.publish(
            savedMeeting.getTenantId(),
            CanonicalCrmEvent.MEETING_ENTITY_TYPE,
            CanonicalCrmEvent.CREATED_EVENT_TYPE,
            savedMeeting.getId(),
            eventMetadata
        );

        if (isVideo) {
            UUID meetingId = savedMeeting.getId();
            // The outer transaction is still open at this point. Run the
            // Connect call only after it commits, exactly once. A rollback
            // skips the call, so no phantom Connect meeting is created.
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        meetingConnectService.syncCreate(meetingId, tenantId, userId);
                    }
                });
            } else {
                meetingConnectService.syncCreate(meetingId, tenantId, userId);
            }
            savedMeeting.setIntegrationStatus(Meeting.IntegrationStatus.PENDING);
            return toResponse(meetingRepository.findByIdAndTenantIdAndDeletedFalse(meetingId, tenantId)
                    .orElse(savedMeeting));
        }
        return toResponse(savedMeeting);
    }

    @Transactional(readOnly = true)
    public Page<MeetingResponse> listMeetings(
            UUID tenantId,
            String entityType,
            UUID entityId,
            Meeting.MeetingStatus status,
            Pageable pageable
    ) {
        Specification<Meeting> spec = Specification.where(MeetingSpecifications.hasTenant(tenantId))
                .and(MeetingSpecifications.notDeleted());

        if (entityType != null && entityId != null) {
            spec = spec.and(MeetingSpecifications.hasEntity(entityType, entityId));
        }

        if (status != null) {
            spec = spec.and(MeetingSpecifications.hasStatus(status));
        }

        // Apply ownership scope filtering
        List<OwnershipScope> userScopes = permissionEvaluatorService.getUserOwnershipScopes(tenantId, tenantContext.getUserId());
        if (!userScopes.contains(OwnershipScope.ALL)) {
            spec = spec.and(MeetingSpecifications.hasOwnerOrAssignedToOrCreatedBy(tenantContext.getUserId()));
        }

        Page<Meeting> meetingPage = meetingRepository.findAll(spec, ListSorting.normalize(pageable, SORTABLE_FIELDS));
        return meetingPage.map(this::toResponse);
    }

    @Transactional(readOnly = true)
    public MeetingResponse getMeeting(UUID id, UUID tenantId) {
        Meeting meeting = findMeetingByIdAndTenant(id, tenantId);

        // RBAC-7: single-record read must respect the meeting:read scope
        // using the module's established creator-based convention.
        UUID currentUserId = tenantContext.getUserId();
        String scope = recordScopeGuard.requireScope(tenantId, currentUserId, "meeting", "read");
        assertMeetingInScope(scope, meeting, currentUserId, tenantId);

        return toResponse(meeting);
    }

    /**
     * RBAC-7 ownership convention for meetings (mirrors hasWritePermission):
     * OWN -> creator is the caller; TEAM -> creator within the caller's team.
     */
    private void assertMeetingInScope(String scope, Meeting meeting, UUID userId, UUID tenantId) {
        boolean allowed = switch (scope) {
            case "ALL" -> true;
            case "OWN" -> userId.equals(meeting.getCreatedBy());
            case "TEAM" -> permissionEvaluatorService.isInSameTeam(tenantId, userId, meeting.getCreatedBy());
            default -> false;
        };
        if (!allowed) {
            throw new com.shivang.crm.shared.exception.PermissionDeniedException("SCOPE_DENIED",
                    "Record is outside your access scope");
        }
    }

    public MeetingResponse updateMeeting(UUID id, UUID tenantId, UUID userId, MeetingUpdateRequest request) {
        Meeting meeting = findMeetingByIdAndTenant(id, tenantId);

        // Check write permission based on ownership
        if (!hasWritePermission(meeting, userId, tenantId)) {
            throw new PermissionDeniedException("No permission to update this meeting");
        }

        // Validate linked entity if changed
        if (request.getEntityType() != null && request.getEntityId() != null) {
            if (!request.getEntityType().equals(meeting.getEntityType())
                    || !request.getEntityId().equals(meeting.getEntityId())) {
                entityResolverService.validateEntityExists(
                        request.getEntityType(),
                        request.getEntityId(),
                        tenantId
                );
            }
        }

        // Update fields
        Meeting.MeetingStatus previousStatus = meeting.getStatus();
        Meeting.MeetingType previousType = meeting.getMeetingType();
        boolean typeChangeToNonVideo = request.getMeetingType() != null
                && request.getMeetingType() != Meeting.MeetingType.VIDEO
                && meeting.getConnectMeetingId() != null;
        if (typeChangeToNonVideo) {
            throw new com.shivang.crm.shared.exception.BusinessException("MEETING_TYPE_LOCKED",
                    "This video meeting already exists in Connect and cannot become a non-video meeting. Cancel it in Connect first.");
        }
        if (request.getSubject() != null) {
            meeting.setSubject(request.getSubject());
        }
        if (request.getDescription() != null) {
            meeting.setDescription(request.getDescription());
        }
        if (request.getAgenda() != null) {
            meeting.setAgenda(request.getAgenda());
        }
        if (request.getLocation() != null) {
            meeting.setLocation(request.getLocation());
        }
        if (request.getMeetingType() != null) {
            meeting.setMeetingType(request.getMeetingType());
        }
        if (request.getStartTime() != null) {
            meeting.setStartTime(request.getStartTime());
        }
        if (request.getEndTime() != null) {
            meeting.setEndTime(request.getEndTime());
        }
        if (request.getAttendees() != null) {
            meeting.setAttendees(request.getAttendees());
        }
        if (request.getStatus() != null) {
            meeting.setStatus(request.getStatus());
        }
        if (request.getRemindAt() != null) {
            meeting.setRemindAt(request.getRemindAt());
        }
        if (request.getRecurrence() != null) {
            meeting.setRecurrence(request.getRecurrence());
        }
        if (request.getCustomData() != null) {
            meeting.setCustomData(request.getCustomData());
        }
        if (request.getEntityType() != null || request.getEntityId() != null) {
            String newEntityType = request.getEntityType() != null
                    ? request.getEntityType()
                    : meeting.getEntityType();

            UUID newEntityId = request.getEntityId() != null
                    ? request.getEntityId()
                    : meeting.getEntityId();

            if (newEntityType == null || newEntityId == null) {
                throw new IllegalArgumentException(
                        "Both entity type and entity ID are required when linking a meeting"
                );
            }

            entityResolverService.validateEntityExists(
                    newEntityType,
                    newEntityId,
                    tenantId
            );

            meeting.setEntityType(newEntityType);
            meeting.setEntityId(newEntityId);
        }
        if (request.getAssignedTo() != null) {
            entityResolverService.resolveUserName(request.getAssignedTo());
            meeting.setAssignedTo(request.getAssignedTo());
        }

        meeting.setUpdatedBy(userId);
        Meeting updatedMeeting = meetingRepository.save(meeting);
        if (updatedMeeting.getRecurrence() != null) {
            recurrenceScheduleService.upsertSchedule(
                    tenantId,
                    ReminderSourceType.MEETING,
                    updatedMeeting.getId(),
                    updatedMeeting.getStartTime(),
                    updatedMeeting.getRemindAt(),
                    updatedMeeting.getRecurrence(),
                    null
            );
        } else {
            recurrenceScheduleService.deactivateSchedule(tenantId, ReminderSourceType.MEETING, updatedMeeting.getId());
        }
        reminderPlanningService.cancelPending(tenantId, ReminderSourceType.MEETING, updatedMeeting.getId());
        reminderPlanningService.planForMeeting(updatedMeeting);
        log.info("Updated meeting {} for tenant {}", id, tenantId);

        if (updatedMeeting.getMeetingType() == Meeting.MeetingType.VIDEO
                && updatedMeeting.getConnectExternalRef() != null) {
            boolean scheduleChanged = request.getSubject() != null
                    || request.getDescription() != null
                    || request.getStartTime() != null
                    || request.getEndTime() != null;
            if (updatedMeeting.getConnectMeetingId() == null) {
                try {
                    Meeting synced = meetingConnectService.retrySync(id, tenantId, userId);
                    updatedMeeting.setConnectMeetingId(synced.getConnectMeetingId());
                    updatedMeeting.setConnectJoinUrl(synced.getConnectJoinUrl());
                    updatedMeeting.setConnectStatus(synced.getConnectStatus());
                    updatedMeeting.setConnectVersion(synced.getConnectVersion());
                    updatedMeeting.setIntegrationStatus(synced.getIntegrationStatus());
                    updatedMeeting.setIntegrationError(synced.getIntegrationError());
                    updatedMeeting.setLastSyncedAt(synced.getLastSyncedAt());
                } catch (Exception ignored) {
                    // retrySync stores SYNC_FAILED itself; local edit stays.
                }
            } else if (scheduleChanged) {
                meetingConnectService.syncUpdate(updatedMeeting, tenantId, userId, true);
            }
        }

        if (updatedMeeting.getStatus() != previousStatus) {
            Map<String, Object> eventMetadata = new HashMap<>();
            if (previousStatus != null) {
                eventMetadata.put("previousStatus", previousStatus.name());
            }
            eventMetadata.put("newStatus", updatedMeeting.getStatus().name());
            eventMetadata.put("actorId", userId.toString());
            eventMetadata.put("actorType", "USER");
            canonicalCrmEventPublisher.publish(
                updatedMeeting.getTenantId(),
                CanonicalCrmEvent.MEETING_ENTITY_TYPE,
                CanonicalCrmEvent.STATUS_CHANGED_EVENT_TYPE,
                updatedMeeting.getId(),
                eventMetadata
            );
        }

        return toResponse(updatedMeeting);
    }

    /**
     * Phase 5.4-C pool fix: this entry point runs WITHOUT a transaction
     * (NOT_SUPPORTED overrides the class-level @Transactional), so no pooled
     * connection is held while meetingConnectService.cancelMeeting waits on
     * Connect HTTP. Each repository call inside runs in its own short
     * transaction; the durable cancel intent is committed by
     * ConnectMeetingOperationTx before any HTTP call. Previously the
     * class-level transaction stayed open across the remote call and, with
     * the nested REQUIRES_NEW writes also needing connections, four
     * concurrent cancels exhausted the 5-connection pool (45 s timeouts,
     * HTTP 500) while still producing the correct final state.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public MeetingResponse cancelMeeting(UUID id, UUID tenantId, UUID userId) {
        Meeting meeting = findMeetingByIdAndTenant(id, tenantId);
        if (!hasWritePermission(meeting, userId, tenantId)) {
            throw new PermissionDeniedException("No permission to cancel this meeting");
        }
        if (meeting.getMeetingType() == Meeting.MeetingType.VIDEO && meeting.getConnectExternalRef() != null) {
            // Phase 5.4-C pool fix: finish and commit this unit of work
            // before the Connect HTTP call, so no pooled connection is held
            // while waiting on Connect. meetingConnectService.cancelMeeting
            // records the durable intent in its own transaction first.
            Meeting cancelled = meetingConnectService.cancelMeeting(id, tenantId, userId);
            recurrenceScheduleService.deactivateSchedule(tenantId, ReminderSourceType.MEETING, id);
            return toResponse(cancelled);
        }
        meeting.cancel(userId);
        Meeting saved = meetingRepository.save(meeting);
        recurrenceScheduleService.deactivateSchedule(tenantId, ReminderSourceType.MEETING, id);
        return toResponse(saved);
    }

    /** Phase 5.4-C pool fix: same treatment as cancelMeeting — retrySync performs remote HTTP, so run without a held transaction/connection. Repository calls keep their own short transactions. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public MeetingResponse retryConnectSync(UUID id, UUID tenantId, UUID userId) {
        Meeting meeting = findMeetingByIdAndTenant(id, tenantId);
        if (!hasWritePermission(meeting, userId, tenantId)) {
            throw new PermissionDeniedException("No permission to retry sync for this meeting");
        }
        if (meeting.getMeetingType() != Meeting.MeetingType.VIDEO) {
            throw new com.shivang.crm.shared.exception.BusinessException("NOT_A_VIDEO_MEETING", "Only video meetings sync to Connect.");
        }
        Meeting synced = meetingConnectService.retrySync(id, tenantId, userId);
        return toResponse(synced);
    }

    public List<MeetingConnectInvitationResponse> listInvitations(UUID id, UUID tenantId, UUID userId) {
        Meeting meeting = findMeetingByIdAndTenant(id, tenantId);
        if (!permissionEvaluatorService.hasPermission(tenantId, userId, "meeting:invite")) {
            throw new PermissionDeniedException("No permission to view meeting invitations");
        }
        assertMeetingInScope(recordScopeGuard.requireScope(tenantId, userId, "meeting", "write"), meeting, userId, tenantId);
        return meetingConnectService.listInvitations(id, tenantId).stream()
                .map(MeetingService::toInvitationResponse).toList();
    }

    public MeetingConnectInvitationResponse createInvitation(UUID id, UUID tenantId, UUID userId,
            MeetingConnectService.InvitationRequest request) {
        Meeting meeting = findMeetingByIdAndTenant(id, tenantId);
        if (!permissionEvaluatorService.hasPermission(tenantId, userId, "meeting:invite")) {
            throw new PermissionDeniedException("No permission to invite meeting participants");
        }
        if (!hasWritePermission(meeting, userId, tenantId)) {
            throw new PermissionDeniedException("No permission to invite to this meeting");
        }
        ConnectMeetingInvitation row = meetingConnectService.createInvitation(id, tenantId, userId, request);
        return toInvitationResponse(row);
    }

    public MeetingConnectInvitationResponse revokeInvitation(UUID id, UUID tenantId, UUID userId, String externalRef) {
        Meeting meeting = findMeetingByIdAndTenant(id, tenantId);
        if (!permissionEvaluatorService.hasPermission(tenantId, userId, "meeting:invite")) {
            throw new PermissionDeniedException("No permission to revoke meeting invitations");
        }
        if (!hasWritePermission(meeting, userId, tenantId)) {
            throw new PermissionDeniedException("No permission to revoke invitations for this meeting");
        }
        ConnectMeetingInvitation row = meetingConnectService.revokeInvitation(id, tenantId, userId, externalRef);
        return toInvitationResponse(row);
    }

    public record MeetingConnectInvitationResponse(
            String externalInvitationRef, String participantKind, String participantSourceUserId,
            String email, String name, String status, String connectInvitationId, String guestJoinUrl) { }

    static MeetingConnectInvitationResponse toInvitationResponse(ConnectMeetingInvitation row) {
        return new MeetingConnectInvitationResponse(
                row.getExternalInvitationRef(), row.getParticipantKind(), row.getParticipantSourceUserId(),
                row.getEmail(), row.getName(), row.getStatus(), row.getConnectInvitationId(), row.getGuestJoinUrl());
    }

    public void deleteMeeting(UUID id, UUID tenantId, UUID userId) {
        Meeting meeting = findMeetingByIdAndTenant(id, tenantId);

        // Check delete permission
        if (!permissionEvaluatorService.hasPermission(tenantId, userId, "meeting:delete")) {
            throw new PermissionDeniedException("No permission to delete meetings");
        }

        // RBAC-7: deletion must also fall within the caller's meeting:delete scope.
        String deleteScope = recordScopeGuard.requireScope(tenantId, userId, "meeting", "delete");
        assertMeetingInScope(deleteScope, meeting, userId, tenantId);

        meeting.setDeleted(true);
        meeting.setUpdatedBy(userId);
        meetingRepository.save(meeting);
        recurrenceScheduleService.deactivateSchedule(tenantId, ReminderSourceType.MEETING, meeting.getId());
        log.info("Soft deleted meeting {} for tenant {}", id, tenantId);
    }

    private Meeting findMeetingByIdAndTenant(UUID id, UUID tenantId) {
        return meetingRepository.findByIdAndTenantIdAndDeletedFalse(id, tenantId)
                .orElseThrow(() -> new NotFoundException("Meeting not found with id: " + id));
    }

    private boolean hasWritePermission(Meeting meeting, UUID userId, UUID tenantId) {
        if (permissionEvaluatorService.hasPermission(tenantId, userId, "meeting:write")) {
            OwnershipScope scope = permissionEvaluatorService.getOwnershipScope(tenantId, userId, "meeting");

            if (scope == OwnershipScope.ALL) {
                return true;
            }

            if (scope == OwnershipScope.TEAM) {
                return permissionEvaluatorService.isInSameTeam(tenantId, userId, meeting.getCreatedBy());
            }

            if (scope == OwnershipScope.OWN) {
                return meeting.getCreatedBy().equals(userId);
            }
        }
        return false;
    }

    private MeetingResponse toResponse(Meeting meeting) {
        MeetingResponse response = MeetingResponse.builder()
                .id(meeting.getId())
                .subject(meeting.getSubject())
                .description(meeting.getDescription())
                .agenda(meeting.getAgenda())
                .location(meeting.getLocation())
                .meetingType(meeting.getMeetingType())
                .startTime(meeting.getStartTime())
                .endTime(meeting.getEndTime())
                .attendees(meeting.getAttendees())
                .entityType(meeting.getEntityType())
                .entityId(meeting.getEntityId())
.entityName(resolveEntityName(meeting.getTenantId(), meeting.getEntityType(), meeting.getEntityId()))
            .status(meeting.getStatus())
                .remindAt(meeting.getRemindAt())
                .recurrence(meeting.getRecurrence())
                .customData(meeting.getCustomData())
                .assignedTo(meeting.getAssignedTo())
                .assigneeName(resolveUserName(meeting.getAssignedTo()))
                .createdAt(meeting.getCreatedAt())
                .updatedAt(meeting.getUpdatedAt())
                .createdBy(meeting.getCreatedBy())
                .updatedBy(meeting.getUpdatedBy())
                .connectExternalRef(meeting.getConnectExternalRef())
                .connectMeetingId(meeting.getConnectMeetingId())
                .connectJoinUrl(meeting.getConnectJoinUrl())
                .connectStatus(meeting.getConnectStatus())
                .integrationStatus(meeting.getIntegrationStatus())
                .integrationError(meeting.getIntegrationError())
                .lastSyncedAt(meeting.getLastSyncedAt())
                .build();

        return response;
    }

    private String resolveEntityName(UUID tenantId, String entityType, UUID entityId) {
        if (entityType == null || entityId == null) {
            return null;
        }
        return entityResolverService.resolveEntityName(entityType, entityId, tenantId);
    }

    private String resolveUserName(UUID userId) {
        if (userId == null) {
            return null;
        }
        try {
            return entityResolverService.resolveUserName(userId);
        } catch (Exception e) {
            return "Unknown User";
        }
    }
}

package com.shivang.crm.modules.call.service;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.shivang.crm.modules.activity.service.ActivityService;
import com.shivang.crm.modules.auth.security.TenantContext;
import com.shivang.crm.modules.call.dto.CallCreateRequest;
import com.shivang.crm.modules.call.dto.CallDispositionRequest;
import com.shivang.crm.modules.call.dto.CallLinkRequest;
import com.shivang.crm.modules.call.dto.CallResponse;
import com.shivang.crm.modules.call.dto.CallUpdateRequest;
import com.shivang.crm.modules.call.entity.Call;
import com.shivang.crm.modules.call.entity.Call.CallStatus;
import com.shivang.crm.modules.call.repository.CallRepository;
import com.shivang.crm.modules.call.repository.CallSpecifications;
import com.shivang.crm.modules.dialer.service.CallProviderLinkService;
import com.shivang.crm.modules.rbac.service.PermissionEvaluatorService;
import com.shivang.crm.modules.recurrence.service.RecurrenceScheduleService;
import com.shivang.crm.modules.reminder.entity.ReminderSourceType;
import com.shivang.crm.modules.reminder.service.ReminderPlanningService;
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
public class CallService {

    private static final java.util.Set<String> SORTABLE_FIELDS = ListSorting.sortable(
            "subject", "callType", "phoneNumber", "startTime", "endTime", "durationMinutes", "status", "followUpAt");

    private final CallRepository callRepository;
    private final PermissionEvaluatorService permissionEvaluatorService;
    private final com.shivang.crm.modules.rbac.service.RecordScopeGuard recordScopeGuard;
    private final EntityResolverService entityResolverService;
    private final ActivityService activityService;
    private final CallProviderLinkService callProviderLinkService;
    private final ReminderPlanningService reminderPlanningService;
    private final RecurrenceScheduleService recurrenceScheduleService;
    private final CanonicalCrmEventPublisher canonicalCrmEventPublisher;

    private final TenantContext tenantContext;

    public CallResponse createCall(UUID tenantId, UUID userId, CallCreateRequest request) {
        // Validate permissions
        if (!permissionEvaluatorService.hasPermission(tenantId, userId, "call:write")) {
            throw new PermissionDeniedException("No permission to create calls");
        }

        // Validate linked entity if provided
        if (request.getEntityType() != null && request.getEntityId() != null) {
            validateEntityAccess(request.getEntityType(), tenantId, userId, "read");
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

        CallStatus status = request.getStatus() != null
        ? request.getStatus()
        : CallStatus.PLANNED;

        Call call = Call.builder()
            .tenantId(tenantId)
            .createdBy(userId)
            .ownerId(userId)
            .subject(request.getSubject())
            .description(request.getDescription())
            .callType(request.getCallType() != null ? request.getCallType() : Call.CallType.OUTGOING)
            .status(status)
            .actorType("USER")
            .phoneNumber(request.getPhoneNumber())
            .startTime(request.getStartTime())
            .endTime(request.getEndTime())
            .entityType(request.getEntityType() != null ? request.getEntityType().toLowerCase(Locale.ROOT) : null)
            .entityId(request.getEntityId())
            .remindAt(request.getRemindAt())
            .recurrence(request.getRecurrence())
            .customData(request.getCustomData())
            .build();

        Call savedCall = callRepository.save(call);
        if (savedCall.getRecurrence() != null) {
            recurrenceScheduleService.upsertSchedule(
                    tenantId,
                    ReminderSourceType.CALL,
                    savedCall.getId(),
                    savedCall.getStartTime(),
                    savedCall.getRemindAt(),
                    savedCall.getRecurrence(),
                    null
            );
        }
        reminderPlanningService.planForCall(savedCall);
        log.info("Created call {} for tenant {}", savedCall.getId(), tenantId);

        Map<String, Object> eventMetadata = new HashMap<>();
        eventMetadata.put("source", "MANUAL");
        eventMetadata.put("actorId", userId.toString());
        eventMetadata.put("actorType", "USER");
        canonicalCrmEventPublisher.publish(
            savedCall.getTenantId(),
            CanonicalCrmEvent.CALL_ENTITY_TYPE,
            CanonicalCrmEvent.CREATED_EVENT_TYPE,
            savedCall.getId(),
            eventMetadata
        );

        return toResponse(savedCall);
    }

    @Transactional(readOnly = true)
    public Page<CallResponse> listCalls(
        UUID tenantId,
        String entityType,
        UUID entityId,
        Call.CallStatus status,
        Pageable pageable
    ) {
        UUID currentUserId = tenantContext.getUserId();
        if (!permissionEvaluatorService.hasPermission(tenantId, currentUserId, "call:read")) {
            throw new PermissionDeniedException("No permission to view calls");
        }

        Specification<Call> spec = Specification.where(CallSpecifications.hasTenant(tenantId))
            .and(CallSpecifications.notDeleted());

        if (entityType != null && entityId != null) {
            spec = spec.and(CallSpecifications.hasEntity(entityType, entityId));
        }

        if (status != null) {
            spec = spec.and(CallSpecifications.hasStatus(status));
        }

        // Apply ownership scope filtering
        List<OwnershipScope> userScopes = permissionEvaluatorService.getUserOwnershipScopes(tenantId, currentUserId);
        if (!userScopes.contains(OwnershipScope.ALL)) {
            spec = spec.and(CallSpecifications.hasOwnerOrAssignedTo(currentUserId));
        }

        Page<Call> callPage = callRepository.findAll(spec, ListSorting.normalize(pageable, SORTABLE_FIELDS));
        return callPage.map(this::toResponse);
    }

    @Transactional(readOnly = true)
    public CallResponse getCall(UUID id, UUID tenantId) {
        UUID currentUserId = tenantContext.getUserId();
        if (!permissionEvaluatorService.hasPermission(tenantId, currentUserId, "call:read")) {
            throw new PermissionDeniedException("No permission to view this call");
        }

        Call call = findCallByIdAndTenant(id, tenantId);

        // RBAC-7: single-record read must respect the call:read scope using
        // the module's established effective-owner convention.
        String scope = recordScopeGuard.requireScope(tenantId, currentUserId, "call", "read");
        assertCallInScope(scope, call, currentUserId, tenantId);

        return toResponse(call);
    }

    /**
     * RBAC-7 ownership convention for calls (mirrors hasWritePermission):
     * OWN -> effective owner is the caller; TEAM -> owner is the caller or a
     * team member.
     */
    private void assertCallInScope(String scope, Call call, UUID userId, UUID tenantId) {
        UUID effectiveOwnerId = resolveEffectiveOwnerId(call);
        boolean allowed = switch (scope) {
            case "ALL" -> true;
            case "OWN" -> userId.equals(effectiveOwnerId);
            case "TEAM" -> userId.equals(effectiveOwnerId)
                    || permissionEvaluatorService.isInSameTeam(tenantId, userId, effectiveOwnerId);
            default -> false;
        };
        if (!allowed) {
            throw new PermissionDeniedException("Record is outside your access scope");
        }
    }

    public CallResponse updateCall(UUID id, UUID tenantId, UUID userId, CallUpdateRequest request) {
        Call call = findCallByIdAndTenant(id, tenantId);

        // Check write permission based on ownership
        if (!hasWritePermission(call, userId, tenantId)) {
            throw new PermissionDeniedException("No permission to update this call");
        }

        // Validate linked entity if changed
        if (request.getEntityType() != null && request.getEntityId() != null) {
            if (!request.getEntityType().equals(call.getEntityType()) || 
                !request.getEntityId().equals(call.getEntityId())) {
                validateEntityAccess(request.getEntityType(), tenantId, userId, "read");
                entityResolverService.validateEntityExists(
                    request.getEntityType(), 
                    request.getEntityId(), 
                    tenantId
                );
            }
        }

        // Update fields
        Call.CallStatus previousStatus = call.getStatus();
        if (request.getSubject() != null) {
            call.setSubject(request.getSubject());
        }
        if (request.getDescription() != null) {
            call.setDescription(request.getDescription());
        }
        if (request.getCallType() != null) {
            call.setCallType(request.getCallType());
        }
        if (request.getPhoneNumber() != null) {
            call.setPhoneNumber(request.getPhoneNumber());
        }
        if (request.getStartTime() != null) {
            call.setStartTime(request.getStartTime());
        }
        if (request.getEndTime() != null) {
            call.setEndTime(request.getEndTime());
        }
        if (request.getStatus() != null) {
            boolean completed = previousStatus == Call.CallStatus.HELD
                    || previousStatus == Call.CallStatus.NOT_HELD;
            if (request.getStatus() == Call.CallStatus.HELD && !completed) {
                call.markAsHeld(userId);
            } else {
                call.setStatus(request.getStatus());
            }
        }
        if (request.getRemindAt() != null) {
            call.setRemindAt(request.getRemindAt());
        }
        if (request.getRecurrence() != null) {
            call.setRecurrence(request.getRecurrence());
        }
        if (request.getCustomData() != null) {
            call.setCustomData(request.getCustomData());
        }

        Call updatedCall = callRepository.save(call);
        if (updatedCall.getRecurrence() != null) {
            recurrenceScheduleService.upsertSchedule(
                    tenantId,
                    ReminderSourceType.CALL,
                    updatedCall.getId(),
                    updatedCall.getStartTime(),
                    updatedCall.getRemindAt(),
                    updatedCall.getRecurrence(),
                    null
            );
        } else {
            recurrenceScheduleService.deactivateSchedule(tenantId, ReminderSourceType.CALL, updatedCall.getId());
        }
        reminderPlanningService.cancelPending(tenantId, ReminderSourceType.CALL, updatedCall.getId());
        reminderPlanningService.planForCall(updatedCall);
        log.info("Updated call {} for tenant {}", id, tenantId);

        boolean previouslyCompleted =
            previousStatus == Call.CallStatus.HELD || previousStatus == Call.CallStatus.NOT_HELD;
        if (!previouslyCompleted && updatedCall.isCompleted()) {
            Map<String, Object> eventMetadata = new HashMap<>();
            if (previousStatus != null) {
                eventMetadata.put("previousStatus", previousStatus.name());
            }
            eventMetadata.put("newStatus", updatedCall.getStatus().name());
            eventMetadata.put("actorId", userId.toString());
            eventMetadata.put("actorType", "USER");
            canonicalCrmEventPublisher.publish(
                updatedCall.getTenantId(),
                CanonicalCrmEvent.CALL_ENTITY_TYPE,
                CanonicalCrmEvent.COMPLETED_EVENT_TYPE,
                updatedCall.getId(),
                eventMetadata
            );
        }

        return toResponse(updatedCall);
    }

    public CallResponse linkCallEntity(UUID id, UUID tenantId, UUID userId, CallLinkRequest request) {
        Call call = findCallByIdAndTenant(id, tenantId);

        if (!hasWritePermission(call, userId, tenantId)) {
            throw new PermissionDeniedException("No permission to link this call");
        }

        validateEntityAccess(request.getEntityType(), tenantId, userId, "read");
        entityResolverService.validateEntityExists(request.getEntityType(), request.getEntityId(), tenantId);

        call.setEntityType(request.getEntityType());
        call.setEntityId(request.getEntityId());
        call.setUpdatedBy(userId);

        Call updatedCall = callRepository.save(call);
        activityService.logActivity(
            tenantId,
            updatedCall.getId(),
            "CALL",
            "CALL_LINKED",
            String.format("Call linked to %s %s", request.getEntityType(), request.getEntityId()),
            userId,
            java.util.Map.of(
                "subType", "CALL_LINKED_TO_ENTITY",
                "linkedEntityType", request.getEntityType(),
                "linkedEntityId", request.getEntityId().toString()
            )
        );

        log.info("Linked call {} to {} {} for tenant {}", id, request.getEntityType(), request.getEntityId(), tenantId);
        return toResponse(updatedCall);
    }

    public CallResponse saveDisposition(UUID id, UUID tenantId, UUID userId, CallDispositionRequest request) {
        Call call = findCallByIdAndTenant(id, tenantId);

        if (!hasWritePermission(call, userId, tenantId)) {
            throw new PermissionDeniedException("No permission to update this call");
        }

        if (!call.isCompleted() && (call.getEndTime() == null || call.getStatus() == null)) {
            throw new com.shivang.crm.shared.exception.BusinessException("INVALID_REQUEST", "Disposition can only be saved for completed calls");
        }

        if (call.getEndTime() == null && call.getStatus() != null && call.getStatus() != Call.CallStatus.HELD && call.getStatus() != Call.CallStatus.NOT_HELD) {
            throw new com.shivang.crm.shared.exception.BusinessException("INVALID_REQUEST", "Disposition can only be saved for completed calls");
        }

        if (request.getDisposition() != null) {
            call.setDisposition(request.getDisposition().trim().toUpperCase());
        }
        if (request.getNotes() != null) {
            call.setNotes(request.getNotes().trim());
        }
        if (request.getNextAction() != null) {
            call.setNextAction(request.getNextAction().trim().toUpperCase());
        }
        if (request.getFollowUpAt() != null) {
            call.setFollowUpAt(request.getFollowUpAt());
        }
        call.setUpdatedBy(userId);

        Call updatedCall = callRepository.save(call);
        java.util.Map<String, Object> metadata = new java.util.HashMap<>();
        metadata.put("subType", "CALL_DISPOSITION_SAVED");
        metadata.put("disposition", request.getDisposition());
        metadata.put("callId", updatedCall.getId().toString());
        metadata.put("entityType", updatedCall.getEntityType());
        metadata.put("entityId", updatedCall.getEntityId() != null ? updatedCall.getEntityId().toString() : null);

        activityService.logActivity(
            tenantId,
            updatedCall.getId(),
            "CALL",
            "CALL_DISPOSITION_SAVED",
            String.format("Call disposition saved: %s", request.getDisposition()),
            userId,
            metadata
        );

        log.info("Saved disposition for call {} for tenant {}", id, tenantId);
        return toResponse(updatedCall);
    }

    public void deleteCall(UUID id, UUID tenantId, UUID userId) {
        Call call = findCallByIdAndTenant(id, tenantId);

        // Check delete permission
        if (!permissionEvaluatorService.hasPermission(tenantId, userId, "call:delete")) {
            throw new PermissionDeniedException("No permission to delete calls");
        }

        call.setDeleted(true);
        callRepository.save(call);
        recurrenceScheduleService.deactivateSchedule(tenantId, ReminderSourceType.CALL, call.getId());
        log.info("Soft deleted call {} for tenant {}", id, tenantId);
    }

    private Call findCallByIdAndTenant(UUID id, UUID tenantId) {
        return callRepository.findByIdAndTenantIdAndDeletedFalse(id, tenantId)
            .orElseThrow(() -> new NotFoundException("Call not found with id: " + id));
    }

    private void validateEntityAccess(String entityType, UUID tenantId, UUID userId, String action) {
        if (entityType == null || userId == null) {
            return;
        }

        String module = switch (entityType.toUpperCase(Locale.ROOT)) {
            case "LEAD" -> "lead";
            case "CONTACT" -> "contact";
            case "ACCOUNT" -> "account";
            case "DEAL" -> "deal";
            default -> null;
        };

        if (module == null) {
            return;
        }

        if (!permissionEvaluatorService.hasPermission(tenantId, userId, module + ":" + action)) {
            throw new PermissionDeniedException("No permission to access " + module + " records");
        }
    }

    private boolean hasWritePermission(
        Call call,
        UUID userId,
        UUID tenantId
) {
    if (call == null || userId == null || tenantId == null) {
        return false;
    }

    if (!permissionEvaluatorService.hasPermission(
            tenantId,
            userId,
            "call:write"
    )) {
        return false;
    }

    OwnershipScope scope =
            permissionEvaluatorService.getOwnershipScope(
                    tenantId,
                    userId,
                    "call"
            );

    if (scope == null) {
        return false;
    }


    UUID effectiveOwnerId = resolveEffectiveOwnerId(call);

    return switch (scope) {
        case ALL -> true;

        case OWN ->
                effectiveOwnerId != null
                        && userId.equals(effectiveOwnerId);

        case TEAM ->
                effectiveOwnerId != null
                        && (
                            userId.equals(effectiveOwnerId)
                            || permissionEvaluatorService.isInSameTeam(
                                    tenantId,
                                    userId,
                                    effectiveOwnerId
                            )
                        );
    };
}

private UUID resolveEffectiveOwnerId(Call call) {
    if (call == null) {
        return null;
    }

    /*
     * Business owner should control OWN/TEAM scope.
     * Inbound webhook calls have ownerId but createdBy is null.
     */
    if (call.getOwnerId() != null) {
        return call.getOwnerId();
    }

    /*
     * Fallback for existing manually created/outbound calls.
     */
    return call.getCreatedBy();
}

    private CallResponse toResponse(Call call) {
        CallResponse response = CallResponse.builder()
            .id(call.getId())
            .subject(call.getSubject())
            .description(call.getDescription())
            .callType(call.getCallType())
            .phoneNumber(call.getPhoneNumber())
            .startTime(call.getStartTime())
            .endTime(call.getEndTime())
            .durationMinutes(call.getDurationMinutes())
            .durationSeconds(call.getDurationSeconds())
            .disposition(call.getDisposition())
            .notes(call.getNotes())
            .nextAction(call.getNextAction())
            .recordingUrl(call.getRecordingUrl())
            .followUpAt(call.getFollowUpAt())
            .entityType(call.getEntityType())
            .entityId(call.getEntityId())
            .entityName(resolveEntityName(call.getTenantId(), call.getEntityType(), call.getEntityId()))
            .status(call.getStatus())
            .remindAt(call.getRemindAt())
            .recurrence(call.getRecurrence())
            .customData(call.getCustomData())
            .createdAt(call.getCreatedAt())
            .updatedAt(call.getUpdatedAt())
            .createdBy(call.getCreatedBy())
            .build();

        // Populate provider link data if available
        try {
            var linkOpt = callProviderLinkService.findByTenantIdAndCallIdAndDeletedFalse(call.getTenantId(), call.getId());
            if (linkOpt.isPresent()) {
                var link = linkOpt.get();
                response.setExternalCallId(link.getExternalCallId());
                if (link.getProvider() != null) {
                    response.setProviderName(link.getProvider().getProviderName());
                }
            }
        } catch (Exception e) {
            log.debug("Could not load provider link for call {}: {}", call.getId(), e.getMessage());
        }

        return response;
    }

    private String resolveEntityName(UUID tenantId, String entityType, UUID entityId) {
        if (entityType == null || entityId == null) {
            return null;
        }
        return entityResolverService.resolveEntityName(entityType, entityId, tenantId);
    }

    // private String resolveUserName(UUID userId) {
    //     if (userId == null) {
    //         return null;
    //     }
    //     try {
    //         return entityResolverService.resolveUserName(userId);
    //     } catch (Exception e) {
    //         return "Unknown User";
    //     }
    // }
}

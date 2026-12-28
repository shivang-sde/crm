package com.shivang.crm.modules.lead.service;

import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.shivang.crm.modules.account.dto.AccountCreateRequest;
import com.shivang.crm.modules.account.dto.AccountResponse;
import com.shivang.crm.modules.account.entity.Account;
import com.shivang.crm.modules.account.repository.AccountRepository;
import com.shivang.crm.modules.account.service.AccountService;
import com.shivang.crm.modules.activity.service.ActivityService;
import com.shivang.crm.modules.auth.repository.UserRepository;
import com.shivang.crm.modules.contact.dto.ContactCreateRequest;
import com.shivang.crm.modules.contact.dto.ContactResponse;
import com.shivang.crm.modules.contact.entity.Contact;
import com.shivang.crm.modules.contact.repository.ContactRepository;
import com.shivang.crm.modules.contact.service.ContactService;
import com.shivang.crm.modules.deal.dto.DealCreateRequest;
import com.shivang.crm.modules.deal.service.DealService;
import com.shivang.crm.modules.lead.dto.LeadConvertRequest;
import com.shivang.crm.modules.lead.dto.LeadConvertResponse;
import com.shivang.crm.modules.lead.dto.LeadCreateRequest;
import com.shivang.crm.modules.lead.dto.LeadResponse;
import com.shivang.crm.modules.lead.dto.LeadUpdateRequest;
import com.shivang.crm.modules.lead.entity.Lead;
import com.shivang.crm.modules.lead.entity.LeadSource;
import com.shivang.crm.modules.lead.entity.LeadStatus;
import com.shivang.crm.modules.lead.mapper.LeadMapper;
import com.shivang.crm.modules.lead.repository.LeadRepository;
import com.shivang.crm.modules.lead.repository.LeadSpecifications;
import com.shivang.crm.modules.lead.repository.LeadSourceRepository;
import com.shivang.crm.modules.lead.repository.LeadStatusRepository;
import com.shivang.crm.modules.rbac.service.PermissionEvaluatorService;
import com.shivang.crm.shared.exception.BusinessException;
import com.shivang.crm.shared.event.CanonicalCrmEvent;
import com.shivang.crm.shared.event.CanonicalCrmEventPublisher;
import com.shivang.crm.shared.sort.ListSorting;
import com.shivang.crm.util.UserUtil;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional(noRollbackFor = {com.shivang.crm.shared.exception.BusinessException.class})
public class LeadService {

    private static final java.util.Set<String> SORTABLE_FIELDS = ListSorting.sortable(
            "firstName", "lastName", "email", "phone", "company", "score", "convertedAt", "lastContactedAt");

    private final LeadRepository leadRepository;
    private final LeadStatusRepository leadStatusRepository;
    private final LeadSourceRepository leadSourceRepository;
    private final LeadMapper leadMapper;

    private final AccountService accountService;
    private final ContactService contactService;
    private final AccountRepository accountRepository;
    private final ContactRepository contactRepository;
    private final DealService dealService;
    private final ActivityService activityService;
    private final EntityHistoryService HistoryService;

    private final UserRepository userRepository;
    private final PermissionEvaluatorService permissionEvaluatorService;
    private final com.shivang.crm.modules.rbac.service.RecordScopeGuard recordScopeGuard;
    private final CanonicalCrmEventPublisher canonicalCrmEventPublisher;

     /**
     * because service beans are singleton beans created at application startup, before any request exists.
     * Get the user ID inside the method, not in the constructor.
     */


    /**
     * RBAC-7: ensures the parent lead is within the caller's read/write scope
     * before nested resources (notes, histories, activities) are served.
     */
    public void assertLeadAccessible(UUID tenantId, UUID leadId, String action) {
        UUID currentUserId = UserUtil.currentUserId();
        String scope = recordScopeGuard.requireScope(tenantId, currentUserId, "lead", action);

        Lead lead = leadRepository.findByIdAndTenantIdAndDeletedFalse(leadId, tenantId)
            .orElseThrow(() -> new RuntimeException("Lead not found"));

        recordScopeGuard.assertWithinOwnerCreatorScope(
                scope, tenantId, currentUserId, lead.getOwnerId(), lead.getCreatedBy());
    }

    /**
     * Create a new lead
     */
    public LeadResponse createLead(UUID tenantId, UUID userId, LeadCreateRequest request) {
        log.info("Creating lead for tenant: {}", tenantId);

        normalizeLeadRequest(request);
        recordScopeGuard.requireScope(tenantId, userId, "lead", "write");
        if (request.getOwnerUserId() != null
                && !request.getOwnerUserId().equals(userId)) {
            recordScopeGuard.requireScope(tenantId, userId, "lead", "assign");
        }

        // Map request to entity
        Lead lead = leadMapper.toEntity(request);
        lead.setTenantId(tenantId);
        lead.setCreatedBy(userId);
        lead.setOwnerId(request.getOwnerUserId() != null ? request.getOwnerUserId() : userId); // Default owner to creator if not provided
        lead.setUpdatedBy(userId);

        // Set status if not provided
        if (lead.getStatus() == null && request.getStatusId() != null) {
            LeadStatus status = leadStatusRepository.findByIdAndTenantId(request.getStatusId(), tenantId)
                .orElseThrow(() -> new RuntimeException("Status not found"));
            lead.setStatus(status);
        } else {
            // If status is not provided, set to default status for the tenant
            LeadStatus defaultStatus = leadStatusRepository.findDefaultStatusByTenant(tenantId)
                .orElseThrow(() -> new RuntimeException("Default status not found for Lead."));
            lead.setStatus(defaultStatus);
        }

        // Resolve the tenant-owned source when provided at creation time.
        if (lead.getSource() == null && request.getSourceId() != null) {
            LeadSource source = leadSourceRepository.findByIdAndTenantId(request.getSourceId(), tenantId)
                .orElseThrow(() -> new BusinessException("VALIDATION_ERROR", "Invalid lead source"));
            lead.setSource(source);
        }

        // Lead-level duplicate detection by email/phone is removed: multiple leads may share email/phone.

        // Save lead
        Lead savedLead = leadRepository.save(lead);

        // Log activity
        HistoryService.logEntityCreated(tenantId, savedLead.getId(), "LEAD", userId);
        Map<String, Object> eventMetadata = new HashMap<>();
        eventMetadata.put("source", "MANUAL");
        eventMetadata.put("createdVia", com.shivang.crm.modules.lead.entity.LeadCreationOrigin.MANUAL.name());
        eventMetadata.put("ingestionConfigId", "");
        eventMetadata.put("ingestionEventId", "");
        eventMetadata.put("actorId", userId.toString());
        eventMetadata.put("actorType", "USER");
        canonicalCrmEventPublisher.publishLeadCreated(
            savedLead.getTenantId(),
            savedLead.getId(),
            eventMetadata
        );

        return leadMapper.toResponse(savedLead);
    }

    public LeadResponse createLeadInternal(UUID tenantId, UUID createdBy, LeadCreateRequest request) {
        return createLeadInternal(tenantId, createdBy, request, Map.of("source", "INTERNAL"));
    }

    public LeadResponse createLeadInternal(
        UUID tenantId,
        UUID createdBy,
        LeadCreateRequest request,
        Map<String, Object> eventMetadata
    ) {
        log.info("Creating ingestion lead for tenant: {} by system actor: {}", tenantId, createdBy);

        Lead lead = leadMapper.toEntity(request);
        lead.setTenantId(tenantId);
        lead.setCreatedBy(createdBy);
        lead.setOwnerId(null);
        lead.setUpdatedBy(createdBy);

        if (lead.getStatus() == null && request.getStatusId() != null) {
            LeadStatus status = leadStatusRepository.findByIdAndTenantId(request.getStatusId(), tenantId)
                .orElseThrow(() -> new RuntimeException("Status not found"));
            lead.setStatus(status);
        } else {
            LeadStatus defaultStatus = leadStatusRepository.findDefaultStatusByTenant(tenantId)
                .orElseThrow(() -> new RuntimeException("Default status not found for Lead."));
            lead.setStatus(defaultStatus);
        }

        if (lead.getSource() == null && request.getSourceId() != null) {
            LeadSource source = leadSourceRepository.findByIdAndTenantId(request.getSourceId(), tenantId)
                .orElseThrow(() -> new BusinessException("VALIDATION_ERROR", "Invalid lead source"));
            lead.setSource(source);
        }

        // Lead-level duplicate detection by email/phone is removed: multiple leads may share email/phone.

        Lead savedLead = leadRepository.save(lead);
        HistoryService.logEntityCreated(tenantId, savedLead.getId(), "LEAD", createdBy);
        Map<String, Object> enrichedEventMetadata = new HashMap<>();
        if (eventMetadata != null) enrichedEventMetadata.putAll(eventMetadata);
        if (!enrichedEventMetadata.containsKey("createdVia")) {
            // Ensure authoritative origin is always present; fallback preserves backward compat
            Object src = enrichedEventMetadata.get("source");
            if ("UNIVERSAL_LEAD_INGESTION".equals(src)) {
                enrichedEventMetadata.put("createdVia", com.shivang.crm.modules.lead.entity.LeadCreationOrigin.LEAD_INGESTION.name());
            } else {
                enrichedEventMetadata.put("createdVia", com.shivang.crm.modules.lead.entity.LeadCreationOrigin.MANUAL.name());
            }
        }
        enrichedEventMetadata.put("actorId", createdBy.toString());
        enrichedEventMetadata.put("actorType", "SYSTEM");
        canonicalCrmEventPublisher.publishLeadCreated(
            savedLead.getTenantId(),
            savedLead.getId(),
            enrichedEventMetadata
        );
        return leadMapper.toResponse(savedLead);
    }

    /**
     * Get lead by ID with tenant isolation
     */
    @Transactional(readOnly = true)
    public LeadResponse getLeadById(UUID id, UUID tenantId) {
        log.info("Fetching lead: {} for tenant: {}", id, tenantId);

        UUID currentUserId = UserUtil.currentUserId();
        String scope = recordScopeGuard.requireScope(tenantId, currentUserId, "lead", "read");

        Lead lead = leadRepository.findByIdAndTenantIdAndDeletedFalse(id, tenantId)
            .orElseThrow(() -> new RuntimeException("Lead not found"));

        recordScopeGuard.assertWithinOwnerCreatorScope(
                scope, tenantId, currentUserId, lead.getOwnerId(), lead.getCreatedBy());

        return leadMapper.toResponse(lead);
    }

    /**
     * List leads with filtering
     */
    @Transactional(readOnly = true)
    public Page<LeadResponse> listLeads(
            UUID tenantId,
            UUID statusId,
            UUID sourceId,
            UUID ownerUserId,
            String searchTerm,
            Boolean isConverted,
            int page,
            int size) {
        return listLeads(tenantId, statusId, sourceId, ownerUserId, searchTerm, isConverted, null, null, page, size);
    }

    @Transactional(readOnly = true)
    public Page<LeadResponse> listLeads(
            UUID tenantId,
            UUID statusId,
            UUID sourceId,
            UUID ownerUserId,
            String searchTerm,
            Boolean isConverted,
            String sort,
            String direction,
            int page,
            int size) {

        log.info("Listing leads for tenant: {} with filters", tenantId);

        UUID currentUserId = UserUtil.currentUserId();

        String accessScope = permissionEvaluatorService.getAccessScope(currentUserId, tenantId, "lead", "read");
        log.info("Access scope for user {} on leads: {}", currentUserId, accessScope);
        
        List<UUID> teamUserIds =
        "TEAM".equals(accessScope)
                ? userRepository.findTeamUserIdsByManagerAndTenant(
                        tenantId,
                        currentUserId
                )
                : Collections.emptyList();

        Specification<Lead> spec =
        LeadSpecifications.buildSpecification(
                tenantId,
                statusId,
                sourceId,
                ownerUserId,
                searchTerm,
                isConverted,
                accessScope,
                currentUserId,
                teamUserIds
        );

        Pageable pageable = ListSorting.pageRequest(page, size, sort, direction, SORTABLE_FIELDS);
        Page<Lead> leads = leadRepository.findAll(spec, pageable);

        return leads.map(leadMapper::toResponse);
    }

    /**
     * Update a lead
     */
    public LeadResponse updateLead(UUID id, UUID tenantId, UUID userId, LeadUpdateRequest request) {
        log.info("Updating lead: {} for tenant: {}", id, tenantId);

        normalizeLeadRequest(request);

        String scope = recordScopeGuard.requireScope(tenantId, userId, "lead", "write");

        Lead lead = leadRepository.findByIdAndTenantIdAndDeletedFalse(id, tenantId)
            .orElseThrow(() -> new RuntimeException("Lead not found"));

        recordScopeGuard.assertWithinOwnerCreatorScope(
                scope, tenantId, userId, lead.getOwnerId(), lead.getCreatedBy());

        // Lead-level duplicate detection by email/phone is removed: multiple leads may share email/phone.

        // Snapshot before mutation for change detection (no-change updates emit nothing)
        String oldFirstName = lead.getFirstName();
        String oldLastName = lead.getLastName();
        String oldEmail = lead.getEmail();
        String oldPhone = lead.getPhone();
        String oldCompany = lead.getCompany();
        Integer oldScore = lead.getScore();
        Map<String, Object> oldCustomData = lead.getCustomData();
        UUID oldSourceId = lead.getSource() != null ? lead.getSource().getId() : null;
        UUID oldStatusIdSnap = lead.getStatus() != null ? lead.getStatus().getId() : null;
        UUID oldOwnerSnap = lead.getOwnerId();

        if (request.getOwnerUserId() != null
                && !request.getOwnerUserId().equals(oldOwnerSnap)) {
            recordScopeGuard.requireScope(tenantId, userId, "lead", "assign");
        }

        // Store old values for activity logging
        Map<String, Object> oldValues = new HashMap<>();
        if (request.getStatusId() != null && !request.getStatusId().equals(lead.getStatus().getId())) {
            oldValues.put("oldStatus", lead.getStatus().getName());
        }
        if (request.getOwnerUserId() != null && !request.getOwnerUserId().equals(lead.getOwnerId())) {
            oldValues.put("oldOwner", lead.getOwnerId());
        }

        // Update entity
        leadMapper.updateEntity(request, lead);
        lead.setUpdatedBy(userId);

        // Update status if needed
        if (request.getStatusId() != null) {
            LeadStatus status = leadStatusRepository.findByIdAndTenantId(request.getStatusId(), tenantId)
                .orElseThrow(() -> new RuntimeException("Status not found"));
            lead.setStatus(status);
        }

        // Update source if provided (tenant-validated; preserve when omitted)
        if (request.getSourceId() != null) {
            LeadSource source = leadSourceRepository.findByIdAndTenantId(request.getSourceId(), tenantId)
                .orElseThrow(() -> new BusinessException("VALIDATION_ERROR", "Invalid lead source"));
            lead.setSource(source);
        }

        // Detect whether any field actually changed (avoid no-change UPDATED)
        java.util.Set<String> changedFields = new java.util.LinkedHashSet<>();
        if (request.getFirstName() != null && !request.getFirstName().equals(oldFirstName)) changedFields.add("firstName");
        if (request.getLastName() != null && !java.util.Objects.equals(request.getLastName(), oldLastName)) changedFields.add("lastName");
        if (request.getEmail() != null && !request.getEmail().equals(oldEmail)) changedFields.add("email");
        if (request.getPhone() != null && !request.getPhone().equals(oldPhone)) changedFields.add("phone");
        if (request.getCompany() != null && !request.getCompany().equals(oldCompany)) changedFields.add("company");
        if (request.getScore() != null && !request.getScore().equals(oldScore)) changedFields.add("score");
        if (request.getCustomData() != null && !request.getCustomData().equals(oldCustomData)) changedFields.add("customData");
        if (request.getSourceId() != null && !request.getSourceId().equals(oldSourceId)) changedFields.add("source");
        if (request.getOwnerUserId() != null && !request.getOwnerUserId().equals(oldOwnerSnap)) changedFields.add("owner");
        if (request.getStatusId() != null && !request.getStatusId().equals(oldStatusIdSnap)) changedFields.add("status");

        Lead updatedLead = leadRepository.save(lead);

        // Log activity
        if (!oldValues.isEmpty()) {
            HistoryService.logEntityUpdated(tenantId, updatedLead.getId(), "LEAD", userId, oldValues);
        }

        // Emit generic LEAD.UPDATED when any field was supplied (persist succeeded and at least one field intent)
        // No-change updates (all null) emit nothing. This is the canonical UPDATED.
        if (!changedFields.isEmpty()) {
            Map<String, Object> updatedEventMetadata = new HashMap<>();
            updatedEventMetadata.put("actorId", userId.toString());
            // Distinguish workflow-caused vs direct user action via causal lineage
            boolean isWorkflowCaused = com.shivang.crm.shared.event.CausalEventContext.get() != null;
            updatedEventMetadata.put("actorType", isWorkflowCaused ? "SYSTEM" : "USER");
            updatedEventMetadata.put("source", isWorkflowCaused ? "WORKFLOW" : "MANUAL");
            updatedEventMetadata.put("changedFields", new java.util.ArrayList<>(changedFields));
            canonicalCrmEventPublisher.publish(
                tenantId,
                CanonicalCrmEvent.LEAD_ENTITY_TYPE,
                CanonicalCrmEvent.UPDATED_EVENT_TYPE,
                updatedLead.getId(),
                updatedEventMetadata
            );
        }

        return leadMapper.toResponse(updatedLead);
    }

    private static void normalizeLeadRequest(LeadCreateRequest request) {
        request.setFirstName(trimToNull(request.getFirstName()));
        request.setLastName(trimToNull(request.getLastName()));
        request.setEmail(trimToNull(request.getEmail()));
        request.setPhone(trimToNull(request.getPhone()));
        request.setCompany(trimToNull(request.getCompany()));
    }

    private static void normalizeLeadRequest(LeadUpdateRequest request) {
        request.setFirstName(trimToNull(request.getFirstName()));
        request.setLastName(trimToNull(request.getLastName()));
        request.setEmail(trimToNull(request.getEmail()));
        request.setPhone(trimToNull(request.getPhone()));
        request.setCompany(trimToNull(request.getCompany()));
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * Assign lead to a user
     */
    public LeadResponse assignLead(UUID id, UUID tenantId, UUID ownerUserId, UUID userId) {
        log.info("Assigning lead: {} to user: {} for tenant: {}", id, ownerUserId, tenantId);

        String scope = recordScopeGuard.requireScope(tenantId, userId, "lead", "assign");

        Lead lead = leadRepository.findByIdAndTenantIdAndDeletedFalse(id, tenantId)
            .orElseThrow(() -> new RuntimeException("Lead not found"));

        recordScopeGuard.assertWithinOwnerCreatorScope(
                scope, tenantId, userId, lead.getOwnerId(), lead.getCreatedBy());

        UUID oldOwner = lead.getOwnerId();
        lead.setOwnerId(ownerUserId);
        lead.setUpdatedBy(userId);

        Lead updatedLead = leadRepository.save(lead);

        boolean ownerChanged = !java.util.Objects.equals(oldOwner, ownerUserId);
        if (ownerChanged) {
            Map<String, Object> eventMetadata = new HashMap<>();
            if (oldOwner != null) {
                eventMetadata.put("previousOwnerId", oldOwner.toString());
            }
            if (ownerUserId != null) {
                eventMetadata.put("newOwnerId", ownerUserId.toString());
            }
            eventMetadata.put("actorId", userId.toString());
            eventMetadata.put("actorType", "USER");
            canonicalCrmEventPublisher.publish(
                tenantId,
                CanonicalCrmEvent.LEAD_ENTITY_TYPE,
                CanonicalCrmEvent.OWNER_CHANGED_EVENT_TYPE,
                updatedLead.getId(),
                eventMetadata
            );
        }

        // Log activity
        Map<String, Object> metadata = new HashMap<>();
        metadata.put("oldOwner", oldOwner);
        metadata.put("newOwner", ownerUserId);
        HistoryService.logEntityUpdated(
            tenantId, updatedLead.getId(), "LEAD", userId, metadata
        );

        return leadMapper.toResponse(updatedLead);
    }

    /**
     * Change lead status
     */
    public LeadResponse changeStatus(UUID id, UUID tenantId, UUID statusId, UUID userId) {
        log.info("Changing status of lead: {} to: {} for tenant: {}", id, statusId, tenantId);

        String scope = recordScopeGuard.requireScope(tenantId, userId, "lead", "write");

        Lead lead = leadRepository.findByIdAndTenantIdAndDeletedFalse(id, tenantId)
            .orElseThrow(() -> new RuntimeException("Lead not found"));

        recordScopeGuard.assertWithinOwnerCreatorScope(
                scope, tenantId, userId, lead.getOwnerId(), lead.getCreatedBy());

        LeadStatus newStatus = leadStatusRepository.findByIdAndTenantId(statusId, tenantId)
            .orElseThrow(() -> new RuntimeException("Status not found"));

        UUID previousStatusId = lead.getStatus() == null ? null : lead.getStatus().getId();
        String oldStatusName = lead.getStatus().getName();
        lead.setStatus(newStatus);
        lead.setUpdatedBy(userId);

        Lead updatedLead = leadRepository.save(lead);

        boolean statusChanged = previousStatusId == null
            || !previousStatusId.equals(newStatus.getId());
        if (statusChanged) {
            Map<String, Object> eventMetadata = new HashMap<>();
            if (previousStatusId != null) {
                eventMetadata.put("previousStatusId", previousStatusId.toString());
                eventMetadata.put("previousStatus", oldStatusName);
            }
            eventMetadata.put("newStatusId", newStatus.getId().toString());
            eventMetadata.put("newStatus", newStatus.getName());
            eventMetadata.put("actorId", userId.toString());
            eventMetadata.put("actorType", "USER");
            canonicalCrmEventPublisher.publish(
                tenantId,
                CanonicalCrmEvent.LEAD_ENTITY_TYPE,
                CanonicalCrmEvent.STATUS_CHANGED_EVENT_TYPE,
                updatedLead.getId(),
                eventMetadata
            );
        }

        // Log activity
        Map<String, Object> metadata = new HashMap<>();
        metadata.put("oldStatus", oldStatusName);
        metadata.put("newStatus", newStatus.getName());
        HistoryService.logEntityUpdated(
            tenantId, updatedLead.getId(), "LEAD", userId, metadata
        );

        return leadMapper.toResponse(updatedLead);
    }

    /**
     * Delete a lead (soft delete can be added later)
     * for now keeo only soft delete, but we can add hard delete if needed.
     * add different delete methods for soft and hard delete, and use soft delete by default.
     */
    public void deleteLead(UUID id, UUID tenantId, UUID userId) {
        log.info("Deleting lead: {} for tenant: {}", id, tenantId);

        String scope = recordScopeGuard.requireScope(tenantId, userId, "lead", "delete");

        Lead lead = leadRepository.findByIdAndTenantIdAndDeletedFalse(id, tenantId)
            .orElseThrow(() -> new RuntimeException("Lead not found"));

        recordScopeGuard.assertWithinOwnerCreatorScope(
                scope, tenantId, userId, lead.getOwnerId(), lead.getCreatedBy());

        lead.softDelete(userId);
        lead.setUpdatedBy(userId);
        leadRepository.save(lead);
    }

    /**
     * Permanently delete a lead (hard delete), subject to a dedicated permission.
     * Dependent records are handled safely via ON DELETE SET NULL foreign keys.
     */
    public void permanentDeleteLead(UUID id, UUID tenantId, UUID userId) {
        log.info("Permanently deleting lead: {} for tenant: {}", id, tenantId);

        boolean allowed = permissionEvaluatorService.hasPermission(userId, tenantId, "lead", "permanent_delete");
        if (!allowed) {
            throw new BusinessException("FORBIDDEN", "Permanent delete permission required");
        }

        String scope = recordScopeGuard.requireScope(tenantId, userId, "lead", "delete");

        Lead lead = leadRepository.findByIdAndTenantIdAndDeletedFalse(id, tenantId)
            .orElseThrow(() -> new RuntimeException("Lead not found"));

        recordScopeGuard.assertWithinOwnerCreatorScope(
                scope, tenantId, userId, lead.getOwnerId(), lead.getCreatedBy());

        // Detach dependent records before deletion to preserve audit/retention data.
        // (FK constraints are also set to ON DELETE SET NULL.)
        // We'll attempt to nullify references in deals via JPA.
        // NOTE: lead_activities will be handled by DB cascade/set null.

        leadRepository.deleteById(id);
    }

    /**
     * Convert a lead into an account/contact, optionally creating one deal.
     *
     * <p>Account/contact lookup reuses what already exists (selected records, a
     * contact with the lead's email, an account with the lead's company name)
     * before creating anything. Without that, a retry after an earlier partial
     * conversion would fail forever on the duplicate account/contact checks.
     *
     * <p>The explicit rollback rule overrides the class-level
     * {@code noRollbackFor = BusinessException}: account, contact, deal, lead and
     * audit events are one unit, so a rejected deal cannot leave a half-converted
     * lead behind.
     */
    @Transactional(rollbackFor = Exception.class)
    public LeadConvertResponse convertLead(UUID id, UUID tenantId, UUID userId, LeadConvertRequest request) {
        log.info("Converting lead: {} for tenant: {}", id, tenantId);

        Lead lead = leadRepository.findByIdAndTenantIdAndDeletedFalse(id, tenantId)
            .orElseThrow(() -> new BusinessException("LEAD_NOT_FOUND", "Lead not found"));

        String convertScope = recordScopeGuard.requireScope(tenantId, userId, "lead", "write");
        recordScopeGuard.assertWithinOwnerCreatorScope(
                convertScope, tenantId, userId, lead.getOwnerId(), lead.getCreatedBy());

        if (Boolean.TRUE.equals(lead.getIsConverted())) {
            throw new BusinessException("ALREADY_CONVERTED", "Lead has already been converted");
        }

        if (request == null) {
            request = LeadConvertRequest.builder().build();
        }

        UUID accountId = request.getAccountId();
        UUID contactId = request.getContactId();
        boolean accountCreated = false;
        boolean contactCreated = false;

        // Explicit selections still go through the services so their record scope
        // is enforced. The lookups below are tenant-scoped auto-reuse.
        if (accountId != null) {
            accountService.getAccountById(accountId, tenantId);
        }

        if (contactId != null) {
            ContactResponse selectedContact = contactService.getContactById(contactId, tenantId);
            if (accountId != null && !accountId.equals(selectedContact.getAccountId())) {
                throw new BusinessException("CONTACT_ACCOUNT_MISMATCH", "Selected contact does not belong to the selected account");
            }
            if (accountId == null) {
                accountId = selectedContact.getAccountId();
            }
        } else if (lead.getEmail() != null && !lead.getEmail().isBlank()) {
            // A previous conversion attempt (or an import) may already have
            // created this contact. Reusing it is what makes retries safe.
            Optional<Contact> existingContact = contactRepository
                .findByTenantIdAndEmailIgnoreCaseAndDeletedFalse(tenantId, lead.getEmail().trim());
            if (existingContact.isPresent()) {
                Contact contact = existingContact.get();
                if (accountId != null && !accountId.equals(contact.getAccountId())) {
                    throw new BusinessException("CONTACT_ACCOUNT_MISMATCH",
                        "A contact with this lead's email already belongs to a different account");
                }
                contactId = contact.getId();
                accountId = contact.getAccountId();
            }
        }

        if (contactId == null && lead.getPhone() != null && !lead.getPhone().isBlank()) {
            Optional<Contact> existingContact = contactRepository
                .findByTenantIdAndPhoneAndDeletedFalse(tenantId, lead.getPhone().trim());
            if (existingContact.isPresent()) {
                Contact contact = existingContact.get();
                if (accountId != null && !accountId.equals(contact.getAccountId())) {
                    throw new BusinessException("CONTACT_ACCOUNT_MISMATCH",
                        "A contact with this lead's phone already belongs to a different account");
                }
                contactId = contact.getId();
                accountId = contact.getAccountId();
            }
        }

        if (accountId == null) {
            accountId = accountRepository
                .findByTenantIdAndNameIgnoreCaseAndDeletedFalse(tenantId, resolveAccountName(lead))
                .map(Account::getId)
                .orElse(null);
        }

        if (accountId == null) {
            AccountCreateRequest accountRequest = AccountCreateRequest.builder()
                .name(resolveAccountName(lead))
                .ownerUserId(lead.getOwnerId())
                .leadId(lead.getId())
                .build();
            AccountResponse createdAccount = accountService.createAccount(tenantId, userId, accountRequest);
            accountId = createdAccount.getId();
            accountCreated = true;
        }

        if (contactId == null) {
            ContactCreateRequest contactRequest = ContactCreateRequest.builder()
                .accountId(accountId)
                .firstName(lead.getFirstName())
                .lastName(lead.getLastName())
                .email(lead.getEmail())
                .phone(lead.getPhone())
                .ownerUserId(lead.getOwnerId())
                .leadId(lead.getId())
                .build();
            ContactResponse createdContact = contactService.createContact(tenantId, userId, contactRequest);
            contactId = createdContact.getId();
            contactCreated = true;
        }

        UUID dealId = null;
        boolean createDeal = request.getDeal() != null || Boolean.TRUE.equals(request.getCreateDeal());
        if (createDeal) {
            DealCreateRequest dealRequest = request.getDeal() != null
                ? request.getDeal()
                : DealCreateRequest.builder().build();

            if (dealRequest.getName() == null || dealRequest.getName().isBlank()) {
                dealRequest.setName(resolveDealName(lead, request.getDealName()));
            }
            // Provenance wins over anything the client put in the nested payload.
            dealRequest.setAccountId(accountId);
            dealRequest.setContactId(contactId);
            dealRequest.setLeadId(lead.getId());
            if (dealRequest.getOwnerUserId() == null) {
                dealRequest.setOwnerUserId(lead.getOwnerId());
            }
            if (dealRequest.getAmount() == null) {
                dealRequest.setAmount(request.getDealAmount());
            }
            if (dealRequest.getLeadSource() == null || dealRequest.getLeadSource().isBlank()) {
                dealRequest.setLeadSource(lead.getSource() != null ? lead.getSource().getName() : null);
            }
            if (dealRequest.getDescription() == null || dealRequest.getDescription().isBlank()) {
                dealRequest.setDescription("Deal created from lead conversion");
            }

            com.shivang.crm.modules.deal.dto.DealResponse dealResponse =
                dealService.createDeal(tenantId, userId, dealRequest);
            dealId = dealResponse.getId();
            activityService.logActivity(
                tenantId,
                dealResponse.getId(),
                "DEAL",
                "DEAL_CREATED_FROM_LEAD",
                "Deal created from lead conversion",
                userId,
                Map.of("leadId", lead.getId(), "accountId", accountId, "contactId", contactId));
        }

        lead.setIsConverted(true);
        lead.setConvertedAt(Instant.now());
        lead.setConvertedAccountId(accountId);
        lead.setConvertedContactId(contactId);
        lead.setUpdatedBy(userId);
        leadRepository.save(lead);

        Map<String, Object> metadata = new HashMap<>();
        metadata.put("accountId", accountId);
        metadata.put("contactId", contactId);
        if (dealId != null) {
            metadata.put("dealId", dealId);
        }

        HistoryService.logEntityUpdated(tenantId, lead.getId(), "LEAD", userId, metadata);
        activityService.logActivity(tenantId, lead.getId(), "LEAD", "CONVERTED", "Lead converted to account and contact", userId, metadata);

        Map<String, Object> eventMetadata = new HashMap<>();
        eventMetadata.put("accountId", accountId.toString());
        eventMetadata.put("contactId", contactId.toString());
        if (dealId != null) {
            eventMetadata.put("dealId", dealId.toString());
        }
        eventMetadata.put("actorId", userId.toString());
        eventMetadata.put("actorType", "USER");
        canonicalCrmEventPublisher.publish(
            lead.getTenantId(),
            CanonicalCrmEvent.LEAD_ENTITY_TYPE,
            CanonicalCrmEvent.CONVERTED_EVENT_TYPE,
            lead.getId(),
            eventMetadata
        );

        if (accountCreated) {
            activityService.logActivity(tenantId, accountId, "ACCOUNT", "ACCOUNT_CREATED_FROM_LEAD", "Account created from lead", userId, Map.of("leadId", lead.getId()));
        }
        if (contactCreated) {
            activityService.logActivity(tenantId, contactId, "CONTACT", "CONTACT_CREATED_FROM_LEAD", "Contact created from lead", userId, Map.of("leadId", lead.getId()));
        }

        return LeadConvertResponse.builder()
            .leadId(lead.getId())
            .accountId(accountId)
            .contactId(contactId)
            .dealId(dealId)
            .build();
    }

    private String resolveAccountName(Lead lead) {
        return lead.getCompany() != null && !lead.getCompany().isBlank()
            ? lead.getCompany().trim()
            : lead.getFullName();
    }

    private String resolveDealName(Lead lead, String requestedName) {
        if (requestedName != null && !requestedName.isBlank()) {
            return requestedName.trim();
        }
        String base = (lead.getCompany() != null && !lead.getCompany().isBlank())
            ? lead.getCompany()
            : lead.getFullName();
        return base + " Opportunity";
    }

    /**
     * Get recent unconverted leads
     */
    @Transactional(readOnly = true)
    public List<LeadResponse> getRecentUnconvertedLeads(UUID tenantId, int limit) {
        List<Lead> leads = leadRepository.findByTenantIdAndIsConvertedFalseAndDeletedFalseOrderByCreatedAtDesc(tenantId, PageRequest.of(0, limit));
        return leadMapper.toResponseList(leads);
    }


}

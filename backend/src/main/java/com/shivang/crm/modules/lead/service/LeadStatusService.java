package com.shivang.crm.modules.lead.service;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.shivang.crm.modules.lead.dto.LeadStatusCreateRequest;
import com.shivang.crm.modules.lead.dto.LeadStatusResponse;
import com.shivang.crm.modules.lead.entity.LeadStatus;
import com.shivang.crm.modules.lead.mapper.LeadStatusMapper;
import com.shivang.crm.modules.lead.repository.LeadStatusRepository;
import com.shivang.crm.shared.exception.BusinessException;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class LeadStatusService {

    private final LeadStatusRepository leadStatusRepository;
    private final LeadStatusMapper leadStatusMapper;

    /**
     * Create a new lead status
     */
    public LeadStatusResponse createStatus(UUID tenantId, LeadStatusCreateRequest request) {
        log.info("Creating lead status for tenant: {}", tenantId);

        String name = normalizeName(request.getName());
        ensureUniqueName(tenantId, name, null);

        LeadStatus status = leadStatusMapper.toEntity(request);
        status.setName(name);
        status.setTenantId(tenantId);

        LeadStatus savedStatus = leadStatusRepository.save(status);
        return leadStatusMapper.toResponse(savedStatus);
    }

    /**
     * Get all statuses for a tenant
     */
    @Transactional(readOnly = true)
    public List<LeadStatusResponse> getStatusesByTenant(UUID tenantId) {
        log.info("Fetching lead statuses for tenant: {}", tenantId);

        List<LeadStatus> statuses = leadStatusRepository.findByTenantIdOrderByDisplayOrder(tenantId);
        return leadStatusMapper.toResponseList(statuses);
    }

    /**
     * Get default status for tenant
     */
    @Transactional(readOnly = true)
    public LeadStatusResponse getDefaultStatus(UUID tenantId) {
        LeadStatus status = leadStatusRepository.findDefaultStatusByTenant(tenantId)
            .orElseThrow(() -> new RuntimeException("Default status not configured for tenant"));

        return leadStatusMapper.toResponse(status);
    }

    /**
     * Update a status
     */
    public LeadStatusResponse updateStatus(UUID id, UUID tenantId, LeadStatusCreateRequest request) {
        log.info("Updating lead status: {} for tenant: {}", id, tenantId);

        LeadStatus status = leadStatusRepository.findByIdAndTenantId(id, tenantId)
            .orElseThrow(() -> new RuntimeException("Status not found"));

        String name = normalizeName(request.getName());
        ensureUniqueName(tenantId, name, id);

        status.setName(name);
        status.setColor(request.getColor());
        status.setDisplayOrder(request.getDisplayOrder());
        status.setIsDefault(request.getIsDefault());
        status.setIsClosed(request.getIsClosed());

        LeadStatus updatedStatus = leadStatusRepository.save(status);
        return leadStatusMapper.toResponse(updatedStatus);
    }

    /**
     * Delete a status
     */
    public void deleteStatus(UUID id, UUID tenantId) {
        log.info("Deleting lead status: {} for tenant: {}", id, tenantId);

        LeadStatus status = leadStatusRepository.findByIdAndTenantId(id, tenantId)
            .orElseThrow(() -> new RuntimeException("Status not found"));

        leadStatusRepository.delete(status);
    }

    private void ensureUniqueName(UUID tenantId, String name, UUID excludedId) {
        leadStatusRepository.findByTenantIdAndName(tenantId, name)
                .filter(existing -> excludedId == null || !existing.getId().equals(excludedId))
                .ifPresent(existing -> {
                    throw new BusinessException(
                            "DUPLICATE",
                            "Duplicate status name is not allowed.");
                });
    }

    private static String normalizeName(String name) {
        return name == null ? null : name.trim();
    }
}

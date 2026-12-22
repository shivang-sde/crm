package com.shivang.crm.modules.lead.service;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.shivang.crm.modules.lead.dto.LeadSourceCreateRequest;
import com.shivang.crm.modules.lead.dto.LeadSourceResponse;
import com.shivang.crm.modules.lead.entity.LeadSource;
import com.shivang.crm.modules.lead.mapper.LeadSourceMapper;
import com.shivang.crm.modules.lead.repository.LeadSourceRepository;
import com.shivang.crm.modules.rbac.service.RecordScopeGuard;
import com.shivang.crm.shared.exception.BusinessException;
import com.shivang.crm.shared.exception.PermissionDeniedException;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class LeadSourceService {

    private final LeadSourceRepository leadSourceRepository;
    private final LeadSourceMapper leadSourceMapper;
    private final RecordScopeGuard recordScopeGuard;

    /**
     * Lead sources are tenant-wide configuration. Admin (ALL) and Manager
     * (TEAM) may maintain them; Employee (OWN) must not.
     */
    private void requireConfigurationScope(UUID tenantId, UUID userId) {
        String scope = recordScopeGuard.requireScope(tenantId, userId, "lead", "write");
        if (!"ALL".equals(scope) && !"TEAM".equals(scope)) {
            throw new PermissionDeniedException(
                    "SCOPE_DENIED",
                    "Lead configuration requires ALL or TEAM scope on lead:write");
        }
    }

    /**
     * Create a new lead source
     */
    public LeadSourceResponse createSource(UUID tenantId, UUID userId, LeadSourceCreateRequest request) {
        log.info("Creating lead source for tenant: {}", tenantId);

        requireConfigurationScope(tenantId, userId);

        String name = normalizeName(request.getName());
        ensureUniqueName(tenantId, name, null);

        LeadSource source = leadSourceMapper.toEntity(request);
        source.setName(name);
        source.setTenantId(tenantId);

        LeadSource savedSource = leadSourceRepository.save(source);
        return leadSourceMapper.toResponse(savedSource);
    }

    /**
     * Get active sources for tenant
     */
    @Transactional(readOnly = true)
    public List<LeadSourceResponse> getActiveSources(UUID tenantId) {
        log.info("Fetching active lead sources for tenant: {}", tenantId);

        List<LeadSource> sources = leadSourceRepository.findActiveSourcesByTenant(tenantId);
        return leadSourceMapper.toResponseList(sources);
    }

    @Transactional(readOnly = true)
    public List<LeadSourceResponse> getSources(UUID tenantId, boolean includeInactive) {
        List<LeadSource> sources = includeInactive
                ? leadSourceRepository.findByTenantIdOrderByName(tenantId)
                : leadSourceRepository.findActiveSourcesByTenant(tenantId);
        return leadSourceMapper.toResponseList(sources);
    }

    /**
     * Update a source
     */
    public LeadSourceResponse updateSource(UUID id, UUID tenantId, UUID userId, LeadSourceCreateRequest request) {
        log.info("Updating lead source: {} for tenant: {}", id, tenantId);

        requireConfigurationScope(tenantId, userId);

        LeadSource source = leadSourceRepository.findByIdAndTenantId(id, tenantId)
            .orElseThrow(() -> new RuntimeException("Source not found"));

        String name = normalizeName(request.getName());
        ensureUniqueName(tenantId, name, id);

        source.setName(name);
        source.setIsActive(request.getIsActive());

        LeadSource updatedSource = leadSourceRepository.save(source);
        return leadSourceMapper.toResponse(updatedSource);
    }

    /**
     * Delete a source
     */
    public void deleteSource(UUID id, UUID tenantId, UUID userId) {
        log.info("Deleting lead source: {} for tenant: {}", id, tenantId);

        requireConfigurationScope(tenantId, userId);

        LeadSource source = leadSourceRepository.findByIdAndTenantId(id, tenantId)
            .orElseThrow(() -> new RuntimeException("Source not found"));

        leadSourceRepository.delete(source);
    }

    private void ensureUniqueName(UUID tenantId, String name, UUID excludedId) {
        leadSourceRepository.findByTenantIdAndName(tenantId, name)
                .filter(existing -> excludedId == null || !existing.getId().equals(excludedId))
                .ifPresent(existing -> {
                    throw new BusinessException(
                            "DUPLICATE",
                            "Duplicate source name is not allowed.");
                });
    }

    private static String normalizeName(String name) {
        return name == null ? null : name.trim();
    }
}

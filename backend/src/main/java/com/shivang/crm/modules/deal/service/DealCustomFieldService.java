package com.shivang.crm.modules.deal.service;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.shivang.crm.modules.deal.dto.DealCustomFieldCreateRequest;
import com.shivang.crm.modules.deal.dto.DealCustomFieldResponse;
import com.shivang.crm.modules.deal.entity.DealCustomField;
import com.shivang.crm.modules.deal.mapper.DealCustomFieldMapper;
import com.shivang.crm.modules.deal.repository.DealCustomFieldRepository;
import com.shivang.crm.modules.rbac.service.RecordScopeGuard;
import com.shivang.crm.shared.exception.BusinessException;
import com.shivang.crm.shared.exception.PermissionDeniedException;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class DealCustomFieldService {

    private final DealCustomFieldRepository dealCustomFieldRepository;
    private final DealCustomFieldMapper dealCustomFieldMapper;
    private final RecordScopeGuard recordScopeGuard;

    public DealCustomFieldResponse createField(
            UUID tenantId,
            UUID userId,
            DealCustomFieldCreateRequest request) {
        log.info("Creating deal custom field: {} for tenant: {}", request.getFieldKey(), tenantId);

        requireTenantConfigurationScope(tenantId, userId, "write");
        ensureUniqueLabel(tenantId, request.getFieldLabel(), null);

        DealCustomField field = dealCustomFieldMapper.toEntity(request);
        field.setFieldKey(request.getFieldKey().trim());
        field.setFieldLabel(request.getFieldLabel().trim());
        field.setTenantId(tenantId);

        DealCustomField savedField = dealCustomFieldRepository.save(field);
        return dealCustomFieldMapper.toResponse(savedField);
    }

    @Transactional(readOnly = true)
    public List<DealCustomFieldResponse> getActiveFields(UUID tenantId) {
        log.info("Fetching active deal custom fields for tenant: {}", tenantId);
        return dealCustomFieldMapper.toResponseList(dealCustomFieldRepository.findActiveFieldsByTenant(tenantId));
    }

    @Transactional(readOnly = true)
    public List<DealCustomFieldResponse> getAllFields(UUID tenantId) {
        log.info("Fetching all deal custom fields for tenant: {}", tenantId);
        return dealCustomFieldMapper.toResponseList(dealCustomFieldRepository.findByTenantIdOrderByDisplayOrder(tenantId));
    }

    public DealCustomFieldResponse updateField(
            UUID id,
            UUID tenantId,
            UUID userId,
            DealCustomFieldCreateRequest request) {
        log.info("Updating deal custom field: {} for tenant: {}", id, tenantId);

        requireTenantConfigurationScope(tenantId, userId, "write");

        DealCustomField field = dealCustomFieldRepository.findByIdAndTenantId(id, tenantId)
            .orElseThrow(() -> new RuntimeException("Custom field not found"));

        ensureUniqueLabel(tenantId, request.getFieldLabel(), id);

        field.setFieldKey(request.getFieldKey().trim());
        field.setFieldLabel(request.getFieldLabel().trim());
        field.setFieldType(request.getFieldType());
        field.setIsRequired(request.getIsRequired());
        field.setIsActive(request.getIsActive());
        field.setDisplayOrder(request.getDisplayOrder());

        if (request.getOptions() != null) {
            field.setOptionsJson(request.getOptions());
        }

        DealCustomField updatedField = dealCustomFieldRepository.save(field);
        return dealCustomFieldMapper.toResponse(updatedField);
    }

    public void deleteField(UUID id, UUID tenantId, UUID userId) {
        log.info("Deleting deal custom field: {} for tenant: {}", id, tenantId);

        requireTenantConfigurationScope(tenantId, userId, "delete");

        DealCustomField field = dealCustomFieldRepository.findByIdAndTenantId(id, tenantId)
            .orElseThrow(() -> new RuntimeException("Custom field not found"));

        dealCustomFieldRepository.delete(field);
    }

    private void requireTenantConfigurationScope(UUID tenantId, UUID userId, String action) {
        String scope = recordScopeGuard.requireScope(tenantId, userId, "deal", action);
        if (!"ALL".equals(scope)) {
            throw new PermissionDeniedException(
                    "SCOPE_DENIED",
                    "Pipeline configuration is tenant-wide and requires ALL scope on deal:" + action);
        }
    }

    private void ensureUniqueLabel(UUID tenantId, String label, UUID excludedId) {
        dealCustomFieldRepository.findByTenantIdAndFieldLabel(tenantId, label.trim())
                .filter(existing -> excludedId == null || !existing.getId().equals(excludedId))
                .ifPresent(existing -> {
                    throw new BusinessException(
                            "DUPLICATE",
                            "Duplicate custome field name is not allowed.");
                });
    }
}

package com.shivang.crm.modules.deal.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.shivang.crm.modules.deal.dto.DealCustomFieldCreateRequest;
import com.shivang.crm.modules.deal.entity.DealCustomField;
import com.shivang.crm.modules.deal.mapper.DealCustomFieldMapper;
import com.shivang.crm.modules.deal.repository.DealCustomFieldRepository;
import com.shivang.crm.modules.rbac.service.RecordScopeGuard;
import com.shivang.crm.shared.exception.BusinessException;
import com.shivang.crm.shared.exception.PermissionDeniedException;

class DealCustomFieldAuthorizationTest {

    private DealCustomFieldRepository repository;
    private RecordScopeGuard scopeGuard;
    private DealCustomFieldService service;

    @BeforeEach
    void setup() {
        repository = mock(DealCustomFieldRepository.class);
        scopeGuard = mock(RecordScopeGuard.class);
        service = new DealCustomFieldService(
                repository,
                mock(DealCustomFieldMapper.class),
                scopeGuard);
    }

    @Test
    void duplicateLabelIsRejectedOnCreate() {
        UUID tenantId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        when(scopeGuard.requireScope(tenantId, userId, "deal", "write")).thenReturn("ALL");
        when(repository.findByTenantIdAndFieldLabel(tenantId, "Segment"))
                .thenReturn(Optional.of(new DealCustomField()));

        DealCustomFieldCreateRequest request = request("Segment");

        assertThatThrownBy(() -> service.createField(tenantId, userId, request))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Duplicate custome field name is not allowed.");
    }

    @Test
    void employeeCannotCreateTenantWideCustomField() {
        UUID tenantId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        when(scopeGuard.requireScope(tenantId, userId, "deal", "write"))
                .thenThrow(new PermissionDeniedException("SCOPE_DENIED", "No ALL scope"));

        assertThatThrownBy(() ->
                service.createField(tenantId, userId, request("Segment")))
                .isInstanceOf(PermissionDeniedException.class);
    }

    @Test
    void duplicateLabelIsRejectedOnUpdateExceptSelf() {
        UUID tenantId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID fieldId = UUID.randomUUID();
        DealCustomField field = new DealCustomField();
        field.setId(fieldId);
        when(scopeGuard.requireScope(tenantId, userId, "deal", "write")).thenReturn("ALL");
        when(repository.findByIdAndTenantId(fieldId, tenantId)).thenReturn(Optional.of(field));
        DealCustomField duplicate = new DealCustomField();
        duplicate.setId(UUID.randomUUID());
        when(repository.findByTenantIdAndFieldLabel(tenantId, "Segment"))
                .thenReturn(Optional.of(duplicate));

        assertThatThrownBy(() ->
                service.updateField(fieldId, tenantId, userId, request("Segment")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Duplicate custome field name is not allowed.");
    }

    private DealCustomFieldCreateRequest request(String label) {
        return DealCustomFieldCreateRequest.builder()
                .fieldKey("segment")
                .fieldLabel(label)
                .fieldType("TEXT")
                .build();
    }
}

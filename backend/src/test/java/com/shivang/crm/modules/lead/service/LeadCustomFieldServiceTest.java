package com.shivang.crm.modules.lead.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.shivang.crm.modules.lead.dto.LeadCustomFieldResponse;
import com.shivang.crm.modules.lead.entity.LeadCustomField;
import com.shivang.crm.modules.lead.mapper.LeadCustomFieldMapper;
import com.shivang.crm.modules.lead.repository.LeadCustomFieldRepository;

class LeadCustomFieldServiceTest {

    private LeadCustomFieldRepository repository;
    private LeadCustomFieldMapper mapper;
    private LeadCustomFieldService service;

    @BeforeEach
    void setup() {
        repository = mock(LeadCustomFieldRepository.class);
        mapper = mock(LeadCustomFieldMapper.class);
        service = new LeadCustomFieldService(repository, mapper, mock(tools.jackson.databind.ObjectMapper.class));
    }

    @Test
    void getActiveFieldsRetrievesTenantScopedDefinitionsInConfiguredOrder() {
        UUID tenantId = UUID.randomUUID();
        LeadCustomField field = LeadCustomField.builder()
                .tenantId(tenantId)
                .fieldKey("vehicle_type")
                .fieldLabel("Vehicle Type")
                .fieldType("TEXT")
                .isActive(true)
                .displayOrder(1)
                .build();
        LeadCustomFieldResponse response = LeadCustomFieldResponse.builder()
                .fieldKey("vehicle_type")
                .fieldLabel("Vehicle Type")
                .fieldType("TEXT")
                .isActive(true)
                .displayOrder(1)
                .build();

        when(repository.findActiveFieldsByTenant(tenantId)).thenReturn(List.of(field));
        when(mapper.toResponseList(List.of(field))).thenReturn(List.of(response));

        List<LeadCustomFieldResponse> result = service.getActiveFields(tenantId);

        assertThat(result).containsExactly(response);
        verify(repository).findActiveFieldsByTenant(tenantId);
    }
}
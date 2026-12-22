package com.shivang.crm.modules.lead.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.shivang.crm.modules.lead.dto.LeadStatusCreateRequest;
import com.shivang.crm.modules.lead.entity.LeadStatus;
import com.shivang.crm.modules.lead.mapper.LeadStatusMapper;
import com.shivang.crm.modules.lead.repository.LeadStatusRepository;
import com.shivang.crm.shared.exception.BusinessException;

class LeadStatusServiceTest {

    private LeadStatusRepository repository;
    private LeadStatusService service;

    @BeforeEach
    void setup() {
        repository = mock(LeadStatusRepository.class);
        service = new LeadStatusService(repository, mock(LeadStatusMapper.class));
    }

    @Test
    void duplicateStatusNameIsRejectedAfterTrim() {
        UUID tenantId = UUID.randomUUID();
        when(repository.findByTenantIdAndName(tenantId, "New"))
                .thenReturn(Optional.of(new LeadStatus()));

        assertThatThrownBy(() ->
                service.createStatus(
                        tenantId,
                        LeadStatusCreateRequest.builder().name(" New ").build()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Duplicate status name is not allowed.");
    }
}

package com.shivang.crm.modules.lead.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.shivang.crm.modules.account.repository.AccountRepository;
import com.shivang.crm.modules.account.service.AccountService;
import com.shivang.crm.modules.activity.service.ActivityService;
import com.shivang.crm.modules.auth.repository.UserRepository;
import com.shivang.crm.modules.contact.repository.ContactRepository;
import com.shivang.crm.modules.contact.service.ContactService;
import com.shivang.crm.modules.deal.service.DealService;
import com.shivang.crm.modules.lead.dto.LeadCreateRequest;
import com.shivang.crm.modules.lead.entity.Lead;
import com.shivang.crm.modules.lead.mapper.LeadMapper;
import com.shivang.crm.modules.lead.repository.LeadRepository;
import com.shivang.crm.modules.lead.repository.LeadSourceRepository;
import com.shivang.crm.modules.lead.repository.LeadStatusRepository;
import com.shivang.crm.modules.rbac.service.PermissionEvaluatorService;
import com.shivang.crm.modules.rbac.service.RecordScopeGuard;
import com.shivang.crm.shared.event.CanonicalCrmEventPublisher;
import com.shivang.crm.shared.exception.PermissionDeniedException;

class LeadServiceAuthorizationTest {

    private RecordScopeGuard recordScopeGuard;
    private LeadService service;

    @BeforeEach
    void setup() {
        recordScopeGuard = mock(RecordScopeGuard.class);
        service = new LeadService(
                mock(LeadRepository.class),
                mock(LeadStatusRepository.class),
                mock(LeadSourceRepository.class),
                mock(LeadMapper.class),
                mock(AccountService.class),
                mock(ContactService.class),
                mock(AccountRepository.class),
                mock(ContactRepository.class),
                mock(DealService.class),
                mock(ActivityService.class),
                mock(EntityHistoryService.class),
                mock(UserRepository.class),
                mock(PermissionEvaluatorService.class),
                recordScopeGuard,
                mock(CanonicalCrmEventPublisher.class));
    }

    @Test
    void employeeCannotAssignAnotherOwnerAtCreateTime() {
        UUID tenantId = UUID.randomUUID();
        UUID employeeId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        when(recordScopeGuard.requireScope(tenantId, employeeId, "lead", "write"))
                .thenReturn("OWN");
        when(recordScopeGuard.requireScope(tenantId, employeeId, "lead", "assign"))
                .thenThrow(new PermissionDeniedException("SCOPE_DENIED", "No assign permission"));

        LeadCreateRequest request = LeadCreateRequest.builder()
                .firstName("Jane")
                .ownerUserId(ownerId)
                .build();

        assertThatThrownBy(() -> service.createLead(tenantId, employeeId, request))
                .isInstanceOf(PermissionDeniedException.class);
        verify(recordScopeGuard).requireScope(tenantId, employeeId, "lead", "assign");
    }

    @Test
    void ownerSelfAssignmentDoesNotRequireAssignPermission() {
        UUID tenantId = UUID.randomUUID();
        UUID employeeId = UUID.randomUUID();
        LeadMapper mapper = mock(LeadMapper.class);
        LeadRepository repository = mock(LeadRepository.class);
        LeadStatusRepository statusRepository = mock(LeadStatusRepository.class);
        Lead lead = new Lead();
        lead.setFirstName("Jane");

        when(mapper.toEntity(any(LeadCreateRequest.class))).thenReturn(lead);
        when(statusRepository.findDefaultStatusByTenant(tenantId))
                .thenReturn(java.util.Optional.of(new com.shivang.crm.modules.lead.entity.LeadStatus()));
        when(repository.save(any(Lead.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(recordScopeGuard.requireScope(tenantId, employeeId, "lead", "write"))
                .thenReturn("OWN");

        service = new LeadService(
                repository, statusRepository, mock(LeadSourceRepository.class), mapper,
                mock(AccountService.class), mock(ContactService.class),
                mock(AccountRepository.class), mock(ContactRepository.class),
                mock(DealService.class), mock(ActivityService.class),
                mock(EntityHistoryService.class), mock(UserRepository.class),
                mock(PermissionEvaluatorService.class), recordScopeGuard,
                mock(CanonicalCrmEventPublisher.class));

        service.createLead(
                tenantId,
                employeeId,
                LeadCreateRequest.builder().firstName("Jane").ownerUserId(employeeId).build());

        verify(recordScopeGuard).requireScope(tenantId, employeeId, "lead", "write");
        verify(recordScopeGuard, org.mockito.Mockito.never())
                .requireScope(tenantId, employeeId, "lead", "assign");
    }
}

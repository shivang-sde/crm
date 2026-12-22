package com.shivang.crm.modules.lead.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.shivang.crm.modules.account.repository.AccountRepository;
import com.shivang.crm.modules.account.service.AccountService;
import com.shivang.crm.modules.activity.service.ActivityService;
import com.shivang.crm.modules.auth.repository.UserRepository;
import com.shivang.crm.modules.contact.repository.ContactRepository;
import com.shivang.crm.modules.contact.service.ContactService;
import com.shivang.crm.modules.deal.service.DealService;
import com.shivang.crm.modules.lead.mapper.LeadMapper;
import com.shivang.crm.modules.lead.repository.LeadRepository;
import com.shivang.crm.modules.lead.repository.LeadSourceRepository;
import com.shivang.crm.modules.lead.repository.LeadStatusRepository;
import com.shivang.crm.modules.rbac.service.PermissionEvaluatorService;
import com.shivang.crm.modules.rbac.service.RecordScopeGuard;
import com.shivang.crm.shared.event.CanonicalCrmEventPublisher;

class LeadTeamScopeTest {

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void managerLeadListUsesTeamUserIds() {
        UUID tenantId = UUID.randomUUID();
        UUID managerId = UUID.randomUUID();
        List<UUID> teamIds = List.of(UUID.randomUUID());
        LeadRepository leadRepository = mock(LeadRepository.class);
        UserRepository userRepository = mock(UserRepository.class);
        PermissionEvaluatorService permissionEvaluator = mock(PermissionEvaluatorService.class);

        when(permissionEvaluator.getAccessScope(managerId, tenantId, "lead", "read"))
                .thenReturn("TEAM");
        when(userRepository.findTeamUserIdsByManagerAndTenant(tenantId, managerId))
                .thenReturn(teamIds);
        when(leadRepository.findAll(any(org.springframework.data.jpa.domain.Specification.class),
                any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(managerId.toString(), null));

        LeadService service = new LeadService(
                leadRepository,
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
                userRepository,
                permissionEvaluator,
                mock(RecordScopeGuard.class),
                mock(CanonicalCrmEventPublisher.class));

        service.listLeads(tenantId, null, null, null, null, null, 0, 20);

        verify(userRepository).findTeamUserIdsByManagerAndTenant(tenantId, managerId);
    }
}

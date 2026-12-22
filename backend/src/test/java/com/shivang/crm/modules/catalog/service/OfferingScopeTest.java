package com.shivang.crm.modules.catalog.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;

import com.shivang.crm.modules.activity.service.ActivityService;
import com.shivang.crm.modules.auth.repository.UserRepository;
import com.shivang.crm.modules.catalog.mapper.OfferingMapper;
import com.shivang.crm.modules.catalog.repository.OfferingRepository;
import com.shivang.crm.modules.deal.repository.DealLineItemRepository;
import com.shivang.crm.modules.entitlement.repository.CustomerEntitlementRepository;
import com.shivang.crm.modules.rbac.service.RecordScopeGuard;
import com.shivang.crm.shared.event.CanonicalCrmEventPublisher;

class OfferingScopeTest {

    @Test
    void managerListUsesTeamScopeAndTeamMembers() {
        OfferingRepository repository = mock(OfferingRepository.class);
        UserRepository userRepository = mock(UserRepository.class);
        RecordScopeGuard scopeGuard = mock(RecordScopeGuard.class);
        UUID tenantId = UUID.randomUUID();
        UUID managerId = UUID.randomUUID();
        List<UUID> teamIds = List.of(UUID.randomUUID());

        when(scopeGuard.requireScope(tenantId, managerId, "offering", "read"))
                .thenReturn("TEAM");
        when(userRepository.findTeamUserIdsByManagerAndTenant(tenantId, managerId))
                .thenReturn(teamIds);
        when(repository.findAll(any(org.springframework.data.jpa.domain.Specification.class),
                any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));

        OfferingService service = new OfferingService(
                repository,
                mock(CustomerEntitlementRepository.class),
                mock(DealLineItemRepository.class),
                mock(CanonicalCrmEventPublisher.class),
                mock(OfferingMapper.class),
                userRepository,
                mock(ActivityService.class),
                scopeGuard);

        service.listOfferings(tenantId, managerId, null, null, null, null, null, 0, 20);

        verify(scopeGuard).requireScope(tenantId, managerId, "offering", "read");
        verify(userRepository).findTeamUserIdsByManagerAndTenant(tenantId, managerId);
    }
}

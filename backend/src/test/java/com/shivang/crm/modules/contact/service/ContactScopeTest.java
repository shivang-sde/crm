package com.shivang.crm.modules.contact.service;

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

import com.shivang.crm.modules.contact.mapper.ContactMapper;
import com.shivang.crm.modules.contact.repository.ContactRepository;
import com.shivang.crm.modules.rbac.service.PermissionEvaluatorService;
import com.shivang.crm.modules.rbac.service.RecordScopeGuard;
import com.shivang.crm.shared.event.CanonicalCrmEventPublisher;

class ContactScopeTest {

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void allScopeUsesTenantWideContactSearch() {
        UUID tenantId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        ContactRepository repository = mock(ContactRepository.class);
        PermissionEvaluatorService permissionEvaluator = mock(PermissionEvaluatorService.class);
        when(permissionEvaluator.getAccessScope(userId, tenantId, "contact", "read"))
                .thenReturn("ALL");
        when(repository.findAll(any(org.springframework.data.jpa.domain.Specification.class),
                any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(userId.toString(), null));

        ContactService service = new ContactService(
                repository,
                mock(RecordScopeGuard.class),
                mock(ContactMapper.class),
                permissionEvaluator,
                mock(CanonicalCrmEventPublisher.class),
                mock(com.shivang.crm.shared.service.CustomerRelationshipValidator.class));

        service.listContacts(tenantId, null, "Jane", 0, 20);

        verify(permissionEvaluator).getAccessScope(userId, tenantId, "contact", "read");
    }
}

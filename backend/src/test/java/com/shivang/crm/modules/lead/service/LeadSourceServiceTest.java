package com.shivang.crm.modules.lead.service;

import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.shivang.crm.modules.auth.repository.UserRepository;
import com.shivang.crm.modules.lead.dto.LeadSourceCreateRequest;
import com.shivang.crm.modules.lead.entity.LeadSource;
import com.shivang.crm.modules.lead.mapper.LeadSourceMapper;
import com.shivang.crm.modules.lead.repository.LeadSourceRepository;
import com.shivang.crm.modules.rbac.service.PermissionEvaluatorService;
import com.shivang.crm.modules.rbac.service.RecordScopeGuard;
import com.shivang.crm.shared.exception.BusinessException;
import com.shivang.crm.shared.exception.PermissionDeniedException;

class LeadSourceServiceTest {

    private LeadSourceRepository repository;
    private LeadSourceMapper mapper;
    private PermissionEvaluatorService permissionEvaluatorService;
    private LeadSourceService service;

    private UUID tenantId;
    private UUID userId;

    @BeforeEach
    void setup() {
        repository = mock(LeadSourceRepository.class);
        mapper = mock(LeadSourceMapper.class);
        permissionEvaluatorService = mock(PermissionEvaluatorService.class);
        service = new LeadSourceService(
                repository,
                mapper,
                new RecordScopeGuard(permissionEvaluatorService, mock(UserRepository.class)));
        tenantId = UUID.randomUUID();
        userId = UUID.randomUUID();
    }

    private void grantScope(String scope) {
        when(permissionEvaluatorService.getAccessScope(userId, tenantId, "lead", "write"))
                .thenReturn(scope);
    }

    private LeadSourceCreateRequest request(String name) {
        return LeadSourceCreateRequest.builder().name(name).build();
    }

    private void stubSave() {
        when(repository.findByTenantIdAndName(tenantId, "Website")).thenReturn(Optional.empty());
        when(mapper.toEntity(any(LeadSourceCreateRequest.class))).thenAnswer(inv -> {
            LeadSource source = new LeadSource();
            source.setName(inv.getArgument(0, LeadSourceCreateRequest.class).getName());
            return source;
        });
        when(repository.save(any(LeadSource.class))).thenAnswer(inv -> inv.getArgument(0));
        when(mapper.toResponse(any(LeadSource.class))).thenReturn(
                com.shivang.crm.modules.lead.dto.LeadSourceResponse.builder().build());
    }

    @Test
    void duplicateSourceNameIsRejectedAfterTrim() {
        grantScope("ALL");
        when(repository.findByTenantIdAndName(tenantId, "Website"))
                .thenReturn(Optional.of(new LeadSource()));

        assertThatThrownBy(() ->
                service.createSource(
                        tenantId,
                        userId,
                        LeadSourceCreateRequest.builder().name(" Website ").build()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Duplicate source name is not allowed.");
    }

    @Test
    void inactiveSourcesAreReturnedWhenRequested() {
        LeadSource inactive = new LeadSource();
        inactive.setName("Inactive");
        inactive.setIsActive(false);
        when(repository.findByTenantIdOrderByName(tenantId))
                .thenReturn(java.util.List.of(inactive));

        service.getSources(tenantId, true);

        verify(repository).findByTenantIdOrderByName(tenantId);
        verify(repository, never()).findActiveSourcesByTenant(any());
    }

    @Test
    void employeeOwnScopeCannotCreateSource() {
        grantScope("OWN");

        assertThatThrownBy(() -> service.createSource(tenantId, userId, request("Website")))
                .isInstanceOf(PermissionDeniedException.class)
                .hasMessageContaining("ALL or TEAM scope");
        verify(repository, never()).save(any(LeadSource.class));
    }

    @Test
    void managerTeamScopeCanCreateSource() {
        grantScope("TEAM");
        stubSave();

        assertThatNoException().isThrownBy(() -> service.createSource(tenantId, userId, request("Website")));
        verify(repository).save(any(LeadSource.class));
    }

    @Test
    void adminAllScopeCanCreateSource() {
        grantScope("ALL");
        stubSave();

        assertThatNoException().isThrownBy(() -> service.createSource(tenantId, userId, request("Website")));
        verify(repository).save(any(LeadSource.class));
    }

    @Test
    void employeeOwnScopeCannotUpdateOrDeleteSource() {
        grantScope("OWN");
        UUID sourceId = UUID.randomUUID();

        assertThatThrownBy(() -> service.updateSource(sourceId, tenantId, userId, request("Website")))
                .isInstanceOf(PermissionDeniedException.class);
        assertThatThrownBy(() -> service.deleteSource(sourceId, tenantId, userId))
                .isInstanceOf(PermissionDeniedException.class);
        verify(repository, never()).delete(any(LeadSource.class));
    }
}

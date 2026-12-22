package com.shivang.crm.modules.rbac.service;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.shivang.crm.modules.auth.security.TenantContext;
import com.shivang.crm.modules.rbac.dto.request.UpdateRoleRequest;
import com.shivang.crm.modules.rbac.entity.Role;
import com.shivang.crm.modules.rbac.mapper.RoleMapper;
import com.shivang.crm.modules.rbac.repository.PermissionRepository;
import com.shivang.crm.modules.rbac.repository.RolePermissionRepository;
import com.shivang.crm.modules.rbac.repository.RoleRepository;
import com.shivang.crm.modules.rbac.repository.UserRoleRepository;

class RoleManagementServiceTest {

    @Test
    void roleUpdateFlushesDeletedPermissionsBeforeReinserting() {
        RoleRepository roleRepository = mock(RoleRepository.class);
        RolePermissionRepository rolePermissionRepository = mock(RolePermissionRepository.class);
        UserRoleRepository userRoleRepository = mock(UserRoleRepository.class);
        PermissionEvaluatorService permissionEvaluator = mock(PermissionEvaluatorService.class);
        TenantContext tenantContext = mock(TenantContext.class);
        UUID tenantId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        UUID roleId = UUID.randomUUID();
        Role role = new Role();
        role.setId(roleId);
        role.setTenantId(tenantId);
        role.setName("MANAGER");

        when(tenantContext.getTenantId()).thenReturn(tenantId);
        when(tenantContext.getUserId()).thenReturn(actorId);
        when(permissionEvaluator.isSuperadmin(actorId)).thenReturn(true);
        when(roleRepository.findById(roleId)).thenReturn(Optional.of(role));
        when(roleRepository.save(role)).thenReturn(role);
        when(rolePermissionRepository.findByRoleId(roleId)).thenReturn(List.of());
        when(roleRepository.findByNameAndTenantId("MANAGER", tenantId))
                .thenReturn(Optional.of(role));
        RoleMapper roleMapper = mock(RoleMapper.class);
        when(roleMapper.toRoleResponse(role, List.of()))
                .thenReturn(new com.shivang.crm.modules.user.dto.response.RoleResponse());

        RoleManagementService service = new RoleManagementService(
                roleRepository,
                mock(com.shivang.crm.modules.auth.repository.UserRepository.class),
                mock(PermissionRepository.class),
                rolePermissionRepository,
                userRoleRepository,
                roleMapper,
                tenantContext,
                permissionEvaluator,
                mock(PermissionCacheEvictor.class));

        UpdateRoleRequest request = new UpdateRoleRequest();
        request.setName("MANAGER");
        request.setPermissions(List.of());

        service.updateRole(roleId, request);

        verify(rolePermissionRepository).flush();
    }
}

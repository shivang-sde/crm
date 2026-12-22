package com.shivang.crm.modules.rbac.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.shivang.crm.modules.auth.entity.User;
import com.shivang.crm.modules.auth.repository.UserRepository;
import com.shivang.crm.modules.auth.security.TenantContext;
import com.shivang.crm.modules.rbac.dto.request.PermissionScopeRequest;
import com.shivang.crm.modules.rbac.dto.request.UpdateRoleRequest;
import com.shivang.crm.modules.rbac.entity.Permission;
import com.shivang.crm.modules.rbac.entity.Role;
import com.shivang.crm.modules.rbac.entity.RolePermission;
import com.shivang.crm.modules.rbac.entity.UserRole;
import com.shivang.crm.modules.rbac.mapper.RoleMapper;
import com.shivang.crm.modules.rbac.repository.PermissionRepository;
import com.shivang.crm.modules.rbac.repository.RolePermissionRepository;
import com.shivang.crm.modules.rbac.repository.RoleRepository;
import com.shivang.crm.modules.rbac.repository.UserRoleRepository;
import com.shivang.crm.modules.user.dto.response.RoleResponse;
import com.shivang.crm.shared.exception.BusinessException;

/**
 * Closure tests for TC_30 (default system role editing), TC_32 (all staff
 * listed under a role) and TC_33 (role update).
 */
class RoleManagementClosureTest {

    private RoleRepository roleRepository;
    private UserRepository userRepository;
    private PermissionRepository permissionRepository;
    private RolePermissionRepository rolePermissionRepository;
    private UserRoleRepository userRoleRepository;
    private RoleMapper roleMapper;
    private TenantContext tenantContext;
    private PermissionEvaluatorService permissionEvaluatorService;
    private PermissionCacheEvictor permissionCacheEvictor;
    private RoleManagementService service;

    private UUID tenantId;
    private UUID actorId;

    @BeforeEach
    void setup() {
        roleRepository = mock(RoleRepository.class);
        userRepository = mock(UserRepository.class);
        permissionRepository = mock(PermissionRepository.class);
        rolePermissionRepository = mock(RolePermissionRepository.class);
        userRoleRepository = mock(UserRoleRepository.class);
        roleMapper = mock(RoleMapper.class);
        tenantContext = mock(TenantContext.class);
        permissionEvaluatorService = mock(PermissionEvaluatorService.class);
        permissionCacheEvictor = mock(PermissionCacheEvictor.class);

        service = new RoleManagementService(
                roleRepository,
                userRepository,
                permissionRepository,
                rolePermissionRepository,
                userRoleRepository,
                roleMapper,
                tenantContext,
                permissionEvaluatorService,
                permissionCacheEvictor);

        tenantId = UUID.randomUUID();
        actorId = UUID.randomUUID();

        when(tenantContext.getTenantId()).thenReturn(tenantId);
        when(tenantContext.getUserId()).thenReturn(actorId);
        // Tenant admin, not platform superadmin.
        when(permissionEvaluatorService.isSuperadmin(actorId)).thenReturn(false);
        when(roleMapper.toRoleResponse(any(Role.class), anyList()))
                .thenAnswer(inv -> new RoleResponse());
        when(rolePermissionRepository.findByRoleId(any())).thenReturn(List.of());
        when(userRoleRepository.findByRoleId(any())).thenReturn(List.of());
        when(permissionEvaluatorService.getAccessScope(actorId, tenantId, "lead", "read"))
                .thenReturn("ALL");
        when(permissionEvaluatorService.getAccessScope(actorId, tenantId, "deal", "write"))
                .thenReturn("ALL");
    }

    private Role role(String name) {
        Role role = new Role();
        role.setId(UUID.randomUUID());
        role.setName(name);
        role.setTenantId(tenantId);
        role.setLevel("TENANT");
        return role;
    }

    private UpdateRoleRequest updateRequest(String name, UUID permissionId) {
        PermissionScopeRequest scope = new PermissionScopeRequest();
        scope.setPermissionId(permissionId);
        scope.setAccessScope("ALL");
        UpdateRoleRequest request = new UpdateRoleRequest();
        request.setName(name);
        request.setDescription("updated");
        request.setPermissions(List.of(scope));
        return request;
    }

    private Permission permission(String module, String action) {
        Permission permission = new Permission();
        permission.setId(UUID.randomUUID());
        permission.setModule(module);
        permission.setAction(action);
        return permission;
    }

    @Test
    void tenantAdminCanUpdateDefaultManagerRole() {
        Role role = role("MANAGER");
        Permission permission = permission("lead", "read");
        when(roleRepository.findById(role.getId())).thenReturn(Optional.of(role));
        when(roleRepository.save(role)).thenReturn(role);
        when(permissionRepository.findById(permission.getId())).thenReturn(Optional.of(permission));
        when(roleRepository.findByNameAndTenantId("MANAGER", tenantId)).thenReturn(Optional.of(role));

        assertThatNoException().isThrownBy(() ->
                service.updateRole(role.getId(), updateRequest("MANAGER", permission.getId())));

        verify(roleRepository).save(role);
        verify(rolePermissionRepository).flush();
        verify(rolePermissionRepository, times(1)).save(any(RolePermission.class));
    }

    @Test
    void tenantAdminCanUpdateDefaultAdminRole() {
        Role role = role("ADMIN");
        Permission permission = permission("lead", "read");
        when(roleRepository.findById(role.getId())).thenReturn(Optional.of(role));
        when(roleRepository.save(role)).thenReturn(role);
        when(permissionRepository.findById(permission.getId())).thenReturn(Optional.of(permission));
        when(roleRepository.findByNameAndTenantId("ADMIN", tenantId)).thenReturn(Optional.of(role));

        assertThatNoException().isThrownBy(() ->
                service.updateRole(role.getId(), updateRequest("ADMIN", permission.getId())));
    }

    @Test
    void platformDefaultRoleRemainsImmutable() {
        Role role = new Role();
        role.setId(UUID.randomUUID());
        role.setName("SUPERADMIN");
        role.setLevel("PLATFORM");
        role.setTenantId(null);
        when(tenantContext.getTenantId()).thenReturn(null);
        when(roleRepository.findById(role.getId())).thenReturn(Optional.of(role));

        assertThatThrownBy(() ->
                service.updateRole(role.getId(), updateRequest("SUPERADMIN", UUID.randomUUID())))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Cannot modify default system roles");
    }

    @Test
    void customRoleUpdateReplacesPermissionsAndSucceeds() {
        Role role = role("SALES");
        Permission oldPermission = permission("lead", "read");
        Permission newPermission = permission("deal", "write");

        RolePermission existing = new RolePermission();
        existing.setRoleId(role.getId());
        existing.setPermissionId(oldPermission.getId());
        existing.setAccessScope("OWN");

        when(roleRepository.findById(role.getId())).thenReturn(Optional.of(role));
        when(roleRepository.save(role)).thenReturn(role);
        when(roleRepository.findByNameAndTenantId("SALES", tenantId)).thenReturn(Optional.of(role));
        when(rolePermissionRepository.findByRoleId(role.getId()))
                .thenReturn(List.of(existing));
        when(permissionRepository.findById(newPermission.getId())).thenReturn(Optional.of(newPermission));

        assertThatNoException().isThrownBy(() ->
                service.updateRole(role.getId(), updateRequest("SALES", newPermission.getId())));

        verify(rolePermissionRepository).deleteAll(List.of(existing));
        verify(rolePermissionRepository).flush();
        verify(rolePermissionRepository).save(any(RolePermission.class));
        assertThat(role.getDescription()).isEqualTo("updated");
    }

    @Test
    void adminRoleResponseListsAllAssignedStaff() {
        Role role = role("ADMIN");
        User admin = new User();
        admin.setId(UUID.randomUUID());
        admin.setFirstName("Ada");
        admin.setLastName("Admin");
        admin.setEmail("ada@example.com");
        admin.setIsActive(true);

        User staff = new User();
        staff.setId(UUID.randomUUID());
        staff.setFirstName("Sam");
        staff.setLastName("Staff");
        staff.setEmail("sam@example.com");
        staff.setIsActive(true);

        UserRole adminLink = new UserRole();
        adminLink.setUserId(admin.getId());
        adminLink.setRoleId(role.getId());
        adminLink.setTenantId(tenantId);
        UserRole staffLink = new UserRole();
        staffLink.setUserId(staff.getId());
        staffLink.setRoleId(role.getId());
        staffLink.setTenantId(tenantId);

        when(roleRepository.findById(role.getId())).thenReturn(Optional.of(role));
        when(userRoleRepository.findByRoleId(role.getId())).thenReturn(List.of(adminLink, staffLink));
        when(userRepository.findAllById(List.of(admin.getId(), staff.getId())))
                .thenReturn(List.of(admin, staff));

        RoleResponse response = service.getRole(role.getId());

        assertThat(response.getIsDefault()).isTrue();
        assertThat(response.getUserCount()).isEqualTo(2);
        assertThat(response.getUsers()).hasSize(2);
        assertThat(response.getUsers())
                .extracting("email")
                .containsExactlyInAnyOrder("ada@example.com", "sam@example.com");
    }
}

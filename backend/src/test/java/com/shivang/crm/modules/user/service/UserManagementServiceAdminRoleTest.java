package com.shivang.crm.modules.user.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.shivang.crm.modules.auth.entity.User;
import com.shivang.crm.modules.auth.repository.UserRepository;
import com.shivang.crm.modules.auth.security.TenantContext;
import com.shivang.crm.modules.rbac.entity.Role;
import com.shivang.crm.modules.rbac.entity.UserRole;
import com.shivang.crm.modules.rbac.repository.RoleRepository;
import com.shivang.crm.modules.rbac.repository.UserRoleRepository;
import com.shivang.crm.modules.rbac.service.PermissionCacheEvictor;
import com.shivang.crm.modules.tenant.repository.TenantRepository;
import com.shivang.crm.modules.tenant.entity.Tenant;
import com.shivang.crm.modules.user.dto.request.CreateUserRequest;
import com.shivang.crm.modules.user.mapper.UserManagementMapper;
import com.shivang.crm.modules.user.dto.response.UserResponse;
import com.shivang.crm.shared.exception.BusinessException;

class UserManagementServiceAdminRoleTest {

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void tenantAdminCannotCreateAnotherAdminProfile() {
        UserRepository userRepository = mock(UserRepository.class);
        UserRoleRepository userRoleRepository = mock(UserRoleRepository.class);
        RoleRepository roleRepository = mock(RoleRepository.class);
        TenantContext tenantContext = mock(TenantContext.class);
        UUID tenantId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        UUID targetRoleId = UUID.randomUUID();

        Role adminRole = new Role();
        adminRole.setId(targetRoleId);
        adminRole.setName("ADMIN");
        adminRole.setTenantId(tenantId);

        User actor = new User();
        actor.setId(actorId);
        actor.setTenantId(tenantId);
        UserRole actorRole = new UserRole();
        actorRole.setTenantId(tenantId);
        actorRole.setRole(adminRole);

        when(tenantContext.hasTenant()).thenReturn(true);
        when(tenantContext.getTenantId()).thenReturn(tenantId);
        when(userRepository.findById(actorId)).thenReturn(Optional.of(actor));
        when(userRoleRepository.findByUserIdAndTenantId(actorId, tenantId))
                .thenReturn(Optional.of(actorRole));
        when(roleRepository.findById(targetRoleId)).thenReturn(Optional.of(adminRole));

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(actorId.toString(), null));

        UserManagementService service = new UserManagementService(
                userRepository,
                userRoleRepository,
                roleRepository,
                mock(PasswordEncoder.class),
                tenantContext,
                mock(TenantRepository.class),
                mock(UserManagementMapper.class),
                mock(PermissionCacheEvictor.class));

        CreateUserRequest request = new CreateUserRequest();
        request.setEmail("new@example.com");
        request.setFirstName("New");
        request.setLastName("Admin");
        request.setPassword("password123");
        request.setRoleId(targetRoleId);

        assertThatThrownBy(() -> service.createUser(request))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("cannot create additional ADMIN");
    }

    @Test
    void tenantUserCreationPersistsManagerId() {
        UserRepository userRepository = mock(UserRepository.class);
        UserRoleRepository userRoleRepository = mock(UserRoleRepository.class);
        RoleRepository roleRepository = mock(RoleRepository.class);
        TenantContext tenantContext = mock(TenantContext.class);
        TenantRepository tenantRepository = mock(TenantRepository.class);
        UserManagementMapper mapper = mock(UserManagementMapper.class);
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
        UUID tenantId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        UUID managerId = UUID.randomUUID();
        UUID managerRoleId = UUID.randomUUID();

        Role adminRole = new Role();
        adminRole.setId(UUID.randomUUID());
        adminRole.setName("ADMIN");
        adminRole.setTenantId(tenantId);
        Role managerRole = new Role();
        managerRole.setId(managerRoleId);
        managerRole.setName("MANAGER");
        managerRole.setTenantId(tenantId);

        User actor = new User();
        actor.setId(actorId);
        actor.setTenantId(tenantId);
        UserRole actorRole = new UserRole();
        actorRole.setTenantId(tenantId);
        actorRole.setRole(adminRole);
        User created = new User();
        created.setId(UUID.randomUUID());
        created.setTenantId(tenantId);

        when(tenantContext.hasTenant()).thenReturn(true);
        when(tenantContext.getTenantId()).thenReturn(tenantId);
        when(userRepository.findById(actorId)).thenReturn(Optional.of(actor));
        when(userRoleRepository.findByUserIdAndTenantId(actorId, tenantId))
                .thenReturn(Optional.of(actorRole));
        when(roleRepository.findById(managerRoleId)).thenReturn(Optional.of(managerRole));
        when(tenantRepository.findById(tenantId)).thenReturn(Optional.of(new Tenant()));
        when(userRepository.countByTenantId(tenantId)).thenReturn(0);
        when(passwordEncoder.encode("password123")).thenReturn("encoded");
        when(userRepository.save(org.mockito.ArgumentMatchers.any(User.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(userRepository.findByTenantIdAndEmail(tenantId, "employee@example.com"))
                .thenReturn(Optional.of(created));
        when(mapper.toUserResponse(org.mockito.ArgumentMatchers.any(User.class),
                org.mockito.ArgumentMatchers.any()))
                .thenReturn(UserResponse.builder().id(created.getId()).build());

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(actorId.toString(), null));

        UserManagementService service = new UserManagementService(
                userRepository,
                userRoleRepository,
                roleRepository,
                passwordEncoder,
                tenantContext,
                tenantRepository,
                mapper,
                mock(PermissionCacheEvictor.class));

        CreateUserRequest request = new CreateUserRequest();
        request.setEmail("employee@example.com");
        request.setFirstName("Employee");
        request.setLastName("User");
        request.setPassword("password123");
        request.setRoleId(managerRoleId);
        request.setManagerId(managerId);

        service.createUser(request);

        verify(userRepository).save(org.mockito.ArgumentMatchers.argThat(
                user -> managerId.equals(user.getManagerId())));
    }
}

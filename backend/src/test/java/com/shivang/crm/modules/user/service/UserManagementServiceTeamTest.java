package com.shivang.crm.modules.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.shivang.crm.modules.auth.entity.User;
import com.shivang.crm.modules.auth.repository.UserRepository;
import com.shivang.crm.modules.auth.security.TenantContext;
import com.shivang.crm.modules.rbac.repository.RoleRepository;
import com.shivang.crm.modules.rbac.repository.UserRoleRepository;
import com.shivang.crm.modules.tenant.repository.TenantRepository;
import com.shivang.crm.modules.user.dto.response.UserResponse;
import com.shivang.crm.modules.user.mapper.UserManagementMapper;
import com.shivang.crm.modules.rbac.service.PermissionCacheEvictor;
import org.springframework.security.crypto.password.PasswordEncoder;

class UserManagementServiceTeamTest {

    @Test
    void managerTeamUsersAreResolvedForTenantContext() {
        UserRepository userRepository = mock(UserRepository.class);
        UserRoleRepository userRoleRepository = mock(UserRoleRepository.class);
        TenantContext tenantContext = mock(TenantContext.class);
        UserManagementMapper mapper = mock(UserManagementMapper.class);
        UUID tenantId = UUID.randomUUID();
        UUID managerId = UUID.randomUUID();
        User employee = new User();
        employee.setId(UUID.randomUUID());
        employee.setTenantId(tenantId);

        when(tenantContext.hasTenant()).thenReturn(true);
        when(tenantContext.getTenantId()).thenReturn(tenantId);
        when(userRepository.findTeamUsersByManagerAndTenant(tenantId, managerId))
                .thenReturn(List.of(employee));
        when(userRoleRepository.findByUserIdAndTenantId(employee.getId(), tenantId))
                .thenReturn(Optional.empty());
        when(mapper.toUserResponse(employee, null))
                .thenReturn(UserResponse.builder().id(employee.getId()).build());

        UserManagementService service = new UserManagementService(
                userRepository,
                userRoleRepository,
                mock(RoleRepository.class),
                mock(PasswordEncoder.class),
                tenantContext,
                mock(TenantRepository.class),
                mapper,
                mock(PermissionCacheEvictor.class));

        List<UserResponse> users = service.getTeamUsers(managerId);

        assertThat(users).hasSize(1);
        verify(userRepository).findTeamUsersByManagerAndTenant(tenantId, managerId);
    }
}

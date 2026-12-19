package com.shivang.crm.modules.connect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.shivang.crm.modules.auth.entity.User;
import com.shivang.crm.modules.auth.repository.UserRepository;
import com.shivang.crm.modules.rbac.entity.Role;
import com.shivang.crm.modules.rbac.entity.UserRole;
import com.shivang.crm.modules.rbac.repository.UserRoleRepository;
import com.shivang.crm.modules.tenant.entity.Tenant;
import com.shivang.crm.modules.tenant.repository.TenantRepository;
import com.shivang.crm.shared.exception.BusinessException;

@ExtendWith(MockitoExtension.class)
@org.mockito.junit.jupiter.MockitoSettings(strictness = org.mockito.quality.Strictness.LENIENT)
class CrmConnectHandoffServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private UserRoleRepository userRoleRepository;

    @Mock
    private TenantRepository tenantRepository;

    @Mock
    private CrmConnectHandoffTokenSigner signer;

    private CrmConnectHandoffService service;

    private UUID userId;
    private UUID tenantId;

    @BeforeEach
    void setUp() {
        service = new CrmConnectHandoffService(userRepository, userRoleRepository, tenantRepository, Optional.of(signer));
        userId = UUID.randomUUID();
        tenantId = UUID.randomUUID();

        when(signer.sign(userId, tenantId, "ADMIN", "user@example.test")).thenReturn(new CrmSignedConnectHandoffToken("dummy-token", java.time.Instant.now().plusSeconds(300), UUID.randomUUID().toString()));
    }

    @Test
    void issue_returns_signed_token_when_user_and_tenant_active() {
        User user = mock(User.class);
        when(user.getIsActive()).thenReturn(true);
        when(user.getId()).thenReturn(userId);
        when(user.getTenantId()).thenReturn(tenantId);
        when(user.getEmail()).thenReturn("user@example.test");

        Tenant tenant = mock(Tenant.class);
        when(tenant.getIsActive()).thenReturn(true);
        when(tenant.getId()).thenReturn(tenantId);

        UserRole userRole = mock(UserRole.class);
        Role role = mock(Role.class);
        when(role.getName()).thenReturn("ADMIN");
        when(userRole.getRole()).thenReturn(role);
        when(userRoleRepository.findByUserIdAndTenantId(userId, tenantId)).thenReturn(java.util.Optional.of(userRole));

        when(userRepository.findByIdAndTenantId(userId, tenantId)).thenReturn(java.util.Optional.of(user));
        when(tenantRepository.findById(tenantId)).thenReturn(java.util.Optional.of(tenant));

        CrmSignedConnectHandoffToken result = service.issue(userId, tenantId);
        assertThat(result.token()).isNotBlank();
        assertThat(result.tokenId()).isNotBlank();
        verify(signer).sign(userId, tenantId, "ADMIN", "user@example.test");
    }

    @Test
    void issue_allows_active_non_admin_member() {
        User user = mock(User.class);
        when(user.getIsActive()).thenReturn(true);
        when(user.getDeleted()).thenReturn(false);
        when(user.getId()).thenReturn(userId);
        when(user.getTenantId()).thenReturn(tenantId);
        when(user.getEmail()).thenReturn("member@example.test");

        Tenant tenant = mock(Tenant.class);
        when(tenant.getIsActive()).thenReturn(true);
        when(tenant.getId()).thenReturn(tenantId);

        UserRole userRole = mock(UserRole.class);
        Role role = mock(Role.class);
        when(role.getName()).thenReturn("MEMBER");
        when(userRole.getRole()).thenReturn(role);
        when(userRoleRepository.findByUserIdAndTenantId(userId, tenantId)).thenReturn(java.util.Optional.of(userRole));
        when(signer.sign(userId, tenantId, "MEMBER", "member@example.test"))
                .thenReturn(new CrmSignedConnectHandoffToken("member-token", java.time.Instant.now().plusSeconds(300), UUID.randomUUID().toString()));

        when(userRepository.findByIdAndTenantId(userId, tenantId)).thenReturn(java.util.Optional.of(user));
        when(tenantRepository.findById(tenantId)).thenReturn(java.util.Optional.of(tenant));

        CrmSignedConnectHandoffToken result = service.issue(userId, tenantId);
        assertThat(result.token()).isEqualTo("member-token");
        verify(signer).sign(userId, tenantId, "MEMBER", "member@example.test");
    }

    @Test
    void issue_rejects_when_user_missing() {
        when(userRepository.findByIdAndTenantId(userId, tenantId)).thenReturn(java.util.Optional.empty());

        assertThatThrownBy(() -> service.issue(userId, tenantId))
                .isInstanceOf(BusinessException.class)
                .extracting(t -> ((BusinessException) t).getErrorCode()).isEqualTo("PRINCIPAL_INELIGIBLE");
        verify(signer, never()).sign(any(), any());
    }

    @Test
    void issue_rejects_when_tenant_missing() {
        User user = mock(User.class);
        when(user.getIsActive()).thenReturn(true);
        when(user.getId()).thenReturn(userId);
        when(user.getTenantId()).thenReturn(tenantId);

        when(userRepository.findByIdAndTenantId(userId, tenantId)).thenReturn(java.util.Optional.of(user));
        when(tenantRepository.findById(tenantId)).thenReturn(java.util.Optional.empty());

        assertThatThrownBy(() -> service.issue(userId, tenantId))
                .isInstanceOf(BusinessException.class)
                .extracting(t -> ((BusinessException) t).getErrorCode()).isEqualTo("PRINCIPAL_INELIGIBLE");
        verify(signer, never()).sign(any(), any());
    }

    @Test
    void issue_rejects_when_user_inactive() {
        User user = mock(User.class);
        when(user.getIsActive()).thenReturn(false);
        when(user.getId()).thenReturn(userId);
        when(user.getTenantId()).thenReturn(tenantId);

        when(userRepository.findByIdAndTenantId(userId, tenantId)).thenReturn(java.util.Optional.of(user));

        assertThatThrownBy(() -> service.issue(userId, tenantId))
                .isInstanceOf(BusinessException.class)
                .extracting(t -> ((BusinessException) t).getErrorCode()).isEqualTo("PRINCIPAL_INELIGIBLE");
        verify(signer, never()).sign(any(), any());
    }

    @Test
    void issue_rejects_when_tenant_inactive() {
        User user = mock(User.class);
        when(user.getIsActive()).thenReturn(true);
        when(user.getId()).thenReturn(userId);
        when(user.getTenantId()).thenReturn(tenantId);

        Tenant tenant = mock(Tenant.class);
        when(tenant.getIsActive()).thenReturn(false);
        when(tenant.getId()).thenReturn(tenantId);

        when(userRepository.findByIdAndTenantId(userId, tenantId)).thenReturn(java.util.Optional.of(user));
        when(tenantRepository.findById(tenantId)).thenReturn(java.util.Optional.of(tenant));

        assertThatThrownBy(() -> service.issue(userId, tenantId))
                .isInstanceOf(BusinessException.class)
                .extracting(t -> ((BusinessException) t).getErrorCode()).isEqualTo("PRINCIPAL_INELIGIBLE");
        verify(signer, never()).sign(any(), any());
    }

    @Test
    void issue_rejects_when_signer_absent() {
        CrmConnectHandoffService noSignerService = new CrmConnectHandoffService(userRepository, userRoleRepository, tenantRepository, Optional.empty());

        User user = mock(User.class);
        when(user.getIsActive()).thenReturn(true);
        when(user.getId()).thenReturn(userId);
        when(user.getTenantId()).thenReturn(tenantId);
        when(user.getEmail()).thenReturn("user@example.test");

        Tenant tenant = mock(Tenant.class);
        when(tenant.getIsActive()).thenReturn(true);
        when(tenant.getId()).thenReturn(tenantId);

        UserRole userRole = mock(UserRole.class);
        Role role = mock(Role.class);
        when(role.getName()).thenReturn("ADMIN");
        when(userRole.getRole()).thenReturn(role);
        when(userRoleRepository.findByUserIdAndTenantId(userId, tenantId)).thenReturn(java.util.Optional.of(userRole));

        when(userRepository.findByIdAndTenantId(userId, tenantId)).thenReturn(java.util.Optional.of(user));
        when(tenantRepository.findById(tenantId)).thenReturn(java.util.Optional.of(tenant));

        assertThatThrownBy(() -> noSignerService.issue(userId, tenantId))
                .isInstanceOf(BusinessException.class)
                .extracting(t -> ((BusinessException) t).getErrorCode())
                .isEqualTo("SIGNING_UNAVAILABLE");
    }

    @Test
    void issue_wraps_signing_failure() {
        User user = mock(User.class);
        when(user.getIsActive()).thenReturn(true);
        when(user.getId()).thenReturn(userId);
        when(user.getTenantId()).thenReturn(tenantId);

        Tenant tenant = mock(Tenant.class);
        when(tenant.getIsActive()).thenReturn(true);
        when(tenant.getId()).thenReturn(tenantId);

        when(user.getEmail()).thenReturn("user@example.test");
        UserRole userRole = mock(UserRole.class);
        Role role = mock(Role.class);
        when(role.getName()).thenReturn("ADMIN");
        when(userRole.getRole()).thenReturn(role);
        when(userRoleRepository.findByUserIdAndTenantId(userId, tenantId)).thenReturn(java.util.Optional.of(userRole));

        when(userRepository.findByIdAndTenantId(userId, tenantId)).thenReturn(java.util.Optional.of(user));
        when(tenantRepository.findById(tenantId)).thenReturn(java.util.Optional.of(tenant));
        when(signer.sign(userId, tenantId, "ADMIN", "user@example.test")).thenThrow(new IllegalStateException("key missing"));

        assertThatThrownBy(() -> service.issue(userId, tenantId))
                .isInstanceOf(BusinessException.class)
                .extracting(t -> ((BusinessException) t).getErrorCode())
                .isEqualTo("SIGNING_UNAVAILABLE");
    }

    @Test
    void issue_rejects_null_user_or_tenant() {
        assertThatThrownBy(() -> service.issue(null, tenantId))
                .isInstanceOf(BusinessException.class)
                .extracting(t -> ((BusinessException) t).getErrorCode())
                .isEqualTo("INVALID_REQUEST");
        assertThatThrownBy(() -> service.issue(userId, null))
                .isInstanceOf(BusinessException.class)
                .extracting(t -> ((BusinessException) t).getErrorCode())
                .isEqualTo("INVALID_REQUEST");
    }
}

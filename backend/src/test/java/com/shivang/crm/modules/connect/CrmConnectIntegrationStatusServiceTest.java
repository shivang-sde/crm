package com.shivang.crm.modules.connect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import com.shivang.crm.modules.auth.entity.User;
import com.shivang.crm.modules.auth.repository.UserRepository;
import com.shivang.crm.modules.tenant.entity.Tenant;
import com.shivang.crm.modules.tenant.repository.TenantRepository;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CrmConnectIntegrationStatusServiceTest {

    @Mock private UserRepository userRepository;
    @Mock private TenantRepository tenantRepository;
    @Mock private CrmConnectHandoffTokenSigner tokenSigner;

    private UUID userId;
    private UUID tenantId;

    @BeforeEach
    void setUp() {
        userId = UUID.randomUUID();
        tenantId = UUID.randomUUID();
    }

    private CrmConnectIntegrationStatusService service(boolean signed) {
        return new CrmConnectIntegrationStatusService(
                userRepository, tenantRepository, signed ? Optional.of(tokenSigner) : Optional.empty());
    }

    private void eligibleUserAndTenant() {
        when(userRepository.findByIdAndTenantIdAndDeletedFalse(userId, tenantId))
                .thenReturn(Optional.of(User.builder().isActive(true).build()));
        when(tenantRepository.findById(tenantId))
                .thenReturn(Optional.of(Tenant.builder().isActive(true).build()));
    }

    @Test
    void available_when_signer_user_and_tenant_are_all_usable() {
        eligibleUserAndTenant();

        CrmConnectIntegrationStatus status = service(true).status(userId, tenantId);

        assertThat(status.signingConfigured()).isTrue();
        assertThat(status.tenantResolved()).isTrue();
        assertThat(status.userEligible()).isTrue();
        assertThat(status.tenantEligible()).isTrue();
        assertThat(status.handoffAvailable()).isTrue();
        assertThat(status.blocker()).isNull();
        assertThat(status.capabilities().get("handoffIssuance"))
                .isEqualTo(CrmConnectIntegrationStatusService.CAPABILITY_AVAILABLE);
    }

    @Test
    void unavailable_when_no_signing_key_is_configured() {
        eligibleUserAndTenant();

        CrmConnectIntegrationStatus status = service(false).status(userId, tenantId);

        assertThat(status.handoffAvailable()).isFalse();
        assertThat(status.blocker()).isEqualTo(CrmConnectIntegrationStatusService.BLOCKER_SIGNING_UNAVAILABLE);
        assertThat(status.capabilities().get("handoffIssuance"))
                .isEqualTo(CrmConnectIntegrationStatusService.CAPABILITY_NOT_IMPLEMENTED);
    }

    @Test
    void unavailable_when_the_crm_user_is_inactive() {
        when(userRepository.findByIdAndTenantIdAndDeletedFalse(userId, tenantId))
                .thenReturn(Optional.of(User.builder().isActive(false).build()));
        when(tenantRepository.findById(tenantId))
                .thenReturn(Optional.of(Tenant.builder().isActive(true).build()));

        CrmConnectIntegrationStatus status = service(true).status(userId, tenantId);

        assertThat(status.userEligible()).isFalse();
        assertThat(status.handoffAvailable()).isFalse();
        assertThat(status.blocker()).isEqualTo(CrmConnectIntegrationStatusService.BLOCKER_PRINCIPAL_INELIGIBLE);
    }

    @Test
    void unavailable_when_the_crm_tenant_is_inactive_or_missing() {
        when(userRepository.findByIdAndTenantIdAndDeletedFalse(userId, tenantId))
                .thenReturn(Optional.of(User.builder().isActive(true).build()));
        when(tenantRepository.findById(tenantId)).thenReturn(Optional.of(Tenant.builder().isActive(false).build()));

        CrmConnectIntegrationStatus inactive = service(true).status(userId, tenantId);
        assertThat(inactive.tenantEligible()).isFalse();
        assertThat(inactive.handoffAvailable()).isFalse();

        when(tenantRepository.findById(tenantId)).thenReturn(Optional.empty());
        CrmConnectIntegrationStatus missing = service(true).status(userId, tenantId);
        assertThat(missing.tenantEligible()).isFalse();
        assertThat(missing.handoffAvailable()).isFalse();
    }

    @Test
    void unavailable_without_a_resolved_principal_or_tenant() {
        CrmConnectIntegrationStatus status = service(true).status(userId, null);

        assertThat(status.tenantResolved()).isFalse();
        assertThat(status.handoffAvailable()).isFalse();
        assertThat(status.blocker()).isEqualTo(CrmConnectIntegrationStatusService.BLOCKER_NO_TENANT_CONTEXT);
        // no lookup is attempted without a tenant
        org.mockito.Mockito.verifyNoInteractions(userRepository, tenantRepository);
    }

    @Test
    void status_reports_open_decisions_and_never_claims_unbuilt_capabilities() {
        eligibleUserAndTenant();

        CrmConnectIntegrationStatus status = service(true).status(userId, tenantId);

        assertThat(status.capabilities().get("directoryExporter"))
                .isEqualTo(CrmConnectIntegrationStatusService.CAPABILITY_AVAILABLE);
        assertThat(status.capabilities().get("serviceAuthentication"))
                .isEqualTo(CrmConnectIntegrationStatusService.CAPABILITY_AVAILABLE);
        assertThat(status.capabilities().get("identityVerification"))
                .isEqualTo(CrmConnectIntegrationStatusService.CAPABILITY_PENDING_DECISION);
        assertThat(status.capabilities().get("workspaceMembershipProvisioning"))
                .isEqualTo(CrmConnectIntegrationStatusService.CAPABILITY_PENDING_DECISION);
        // Connect's own state is not observable from here, so it is not reported as healthy.
        assertThat(status.capabilities().get("handoffExchange"))
                .isEqualTo(CrmConnectIntegrationStatusService.CAPABILITY_EXTERNAL);
        assertThat(status.pendingDecisions()).isNotEmpty();

        // No key material, key id or token can appear in the payload.
        String rendered = status.toString() + status.capabilities() + status.pendingDecisions();
        assertThat(rendered).doesNotContain("PRIVATE KEY", "keyPath", "kid", "token");
    }
}

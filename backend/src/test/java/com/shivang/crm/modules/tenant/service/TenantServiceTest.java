package com.shivang.crm.modules.tenant.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.shivang.crm.modules.auth.repository.UserRepository;
import com.shivang.crm.modules.auth.security.TenantContext;
import com.shivang.crm.modules.tenant.dto.TenantResponseDTO;
import com.shivang.crm.modules.tenant.entity.Tenant;
import com.shivang.crm.modules.tenant.repository.TenantRepository;

class TenantServiceTest {

    private TenantRepository tenantRepository;
    private UserRepository userRepository;
    private TenantContext tenantContext;
    private TenantService service;

    @BeforeEach
    void setup() {
        tenantRepository = mock(TenantRepository.class);
        userRepository = mock(UserRepository.class);
        tenantContext = mock(TenantContext.class);
        service = new TenantService(tenantRepository, userRepository, tenantContext);
    }

    @Test
    void expiredSubscriptionIsReportedInactiveForResellerDashboard() {
        UUID tenantId = UUID.randomUUID();
        UUID resellerId = UUID.randomUUID();
        Tenant tenant = tenant(tenantId, resellerId);
        tenant.setSubscriptionEndDate(LocalDate.now().minusDays(1));

        when(tenantRepository.findByIdAndDeletedFalse(tenantId)).thenReturn(Optional.of(tenant));
        when(userRepository.countByTenantId(tenantId)).thenReturn(0);

        TenantResponseDTO response = service.getTenant(tenantId, resellerId, "RESELLER");

        assertThat(response.getIsActive()).isFalse();
    }

    @Test
    void resellerCanActivateAndDeactivateOwnedTenant() {
        UUID tenantId = UUID.randomUUID();
        UUID resellerId = UUID.randomUUID();
        Tenant tenant = tenant(tenantId, resellerId);
        tenant.setSubscriptionEndDate(LocalDate.now().plusDays(30));

        when(tenantRepository.findByIdAndDeletedFalse(tenantId)).thenReturn(Optional.of(tenant));
        when(userRepository.countByTenantId(tenantId)).thenReturn(0);

        assertThat(service.deactivateTenant(tenantId, resellerId, "RESELLER").getIsActive()).isFalse();
        assertThat(service.activateTenant(tenantId, resellerId, "RESELLER").getIsActive()).isTrue();
        verify(tenantRepository, org.mockito.Mockito.times(2)).save(tenant);
    }

    @Test
    void resellerCanSoftDeleteOwnedTenant() {
        UUID tenantId = UUID.randomUUID();
        UUID resellerId = UUID.randomUUID();
        Tenant tenant = tenant(tenantId, resellerId);

        when(tenantRepository.findByIdAndDeletedFalse(tenantId)).thenReturn(Optional.of(tenant));

        service.deleteTenant(tenantId, resellerId, "RESELLER");

        assertThat(tenant.isDeleted()).isTrue();
        assertThat(tenant.getIsActive()).isFalse();
        assertThat(tenant.getDeletedBy()).isEqualTo(resellerId);
        verify(tenantRepository).save(tenant);
    }

    private Tenant tenant(UUID tenantId, UUID resellerId) {
        Tenant tenant = new Tenant();
        tenant.setId(tenantId);
        tenant.setName("Tenant");
        tenant.setSlug("tenant-" + tenantId);
        tenant.setResellerId(resellerId);
        tenant.setIsActive(true);
        return tenant;
    }
}

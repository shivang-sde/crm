package com.shivang.crm.modules.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.shivang.crm.modules.auth.security.TenantContext;
import com.shivang.crm.modules.rbac.service.PermissionEvaluatorService;
import com.shivang.crm.modules.tenant.repository.TenantRepository;

class AnalyticsScopeResolverTest {

    @Test
    void employeeReportReadOwnResolvesToUserAnalyticsScope() {
        TenantContext tenantContext = mock(TenantContext.class);
        PermissionEvaluatorService permissionEvaluator = mock(PermissionEvaluatorService.class);
        TenantRepository tenantRepository = mock(TenantRepository.class);
        UUID tenantId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        when(tenantContext.getUserId()).thenReturn(userId);
        when(tenantContext.getUserLevel()).thenReturn("TENANT");
        when(tenantContext.getTenantId()).thenReturn(tenantId);
        when(tenantContext.requireTenantId()).thenReturn(tenantId);
        when(tenantContext.hasTenant()).thenReturn(true);
        when(permissionEvaluator.getAccessScope(userId, tenantId, "report", "read"))
                .thenReturn("OWN");

        AnalyticsScopeResolver resolver =
                new AnalyticsScopeResolver(tenantContext, permissionEvaluator, tenantRepository);

        AnalyticsContext context = resolver.resolve(null, null);

        assertThat(context.scope()).isEqualTo(AnalyticsScope.USER);
        assertThat(context.tenantId()).isEqualTo(tenantId);
        assertThat(context.userId()).isEqualTo(userId);
    }
}

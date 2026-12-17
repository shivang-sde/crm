package com.shivang.crm.modules.connect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.Authentication;

import com.shivang.crm.modules.auth.security.TenantContext;
import com.shivang.crm.shared.exception.BusinessException;
import com.shivang.crm.shared.dto.ApiResponse;

@ExtendWith(MockitoExtension.class)
@org.mockito.junit.jupiter.MockitoSettings(strictness = org.mockito.quality.Strictness.LENIENT)
class CrmConnectHandoffControllerTest {

    @Mock
    private CrmConnectHandoffService handoffService;

    @Mock
    private CrmConnectIntegrationStatusService statusService;

    @Mock
    private TenantContext tenantContext;

    private CrmConnectHandoffController controller;

    @Mock
    private Authentication authentication;

    private UUID userId;
    private UUID tenantId;

    @BeforeEach
    void setUp() {
        controller = new CrmConnectHandoffController(handoffService, statusService, tenantContext);
        userId = UUID.randomUUID();
        tenantId = UUID.randomUUID();

        when(authentication.getPrincipal()).thenReturn(userId.toString());
        when(authentication.isAuthenticated()).thenReturn(true);
        when(tenantContext.getUserId()).thenReturn(userId);
        when(tenantContext.getTenantId()).thenReturn(tenantId);
        when(tenantContext.hasTenant()).thenReturn(true);
    }

    @Test
    void rejects_unauthenticated() {
        when(authentication.getPrincipal()).thenReturn(null);
        when(authentication.isAuthenticated()).thenReturn(false);

        assertThatThrownBy(() -> controller.initiateHandoff(null, null, authentication))
                .isInstanceOf(BusinessException.class)
                .extracting(t -> ((BusinessException) t).getErrorCode())
                .isEqualTo("UNAUTHORIZED");
    }

    @Test
    void no_params_uses_authenticated_context() {
        controller.initiateHandoff(null, null, authentication);
        verify(handoffService).issue(userId, tenantId);
    }

    @Test
    void confirms_supplied_userId() {
        controller.initiateHandoff(userId.toString(), null, authentication);
        verify(handoffService).issue(userId, tenantId);
    }

    @Test
    void confirms_supplied_tenantId() {
        controller.initiateHandoff(null, tenantId.toString(), authentication);
        verify(handoffService).issue(userId, tenantId);
    }

    @Test
    void confirms_both_params() {
        controller.initiateHandoff(userId.toString(), tenantId.toString(), authentication);
        verify(handoffService).issue(userId, tenantId);
    }

    @Test
    void rejects_userId_mismatch() {
        String wrong = UUID.randomUUID().toString();
        assertThatThrownBy(() -> controller.initiateHandoff(wrong, null, authentication))
                .isInstanceOf(BusinessException.class)
                .extracting(t -> ((BusinessException) t).getErrorCode())
                .isEqualTo("IDENTITY_MISMATCH");
    }

    @Test
    void rejects_tenantId_mismatch() {
        String wrong = UUID.randomUUID().toString();
        assertThatThrownBy(() -> controller.initiateHandoff(null, wrong, authentication))
                .isInstanceOf(BusinessException.class)
                .extracting(t -> ((BusinessException) t).getErrorCode())
                .isEqualTo("IDENTITY_MISMATCH");
    }

    @Test
    void rejects_invalid_uuid_params() {
        assertThatThrownBy(() -> controller.initiateHandoff("not-a-uuid", null, authentication))
                .isInstanceOf(BusinessException.class)
                .extracting(t -> ((BusinessException) t).getErrorCode())
                .isEqualTo("IDENTITY_MISMATCH");
    }

    @Test
    void status_uses_the_authenticated_context_only() {
        when(statusService.status(userId, tenantId)).thenReturn(new CrmConnectIntegrationStatus(
                true, true, true, true, true, null, java.util.Map.of(), java.util.List.of()));

        var response = controller.status(authentication);

        verify(statusService).status(userId, tenantId);
        assertThat(((ApiResponse<?>) response.getBody()).isSuccess()).isTrue();
    }

    @Test
    void status_rejects_an_unauthenticated_caller() {
        when(authentication.getPrincipal()).thenReturn(null);

        assertThatThrownBy(() -> controller.status(authentication))
                .isInstanceOf(BusinessException.class)
                .extracting(t -> ((BusinessException) t).getErrorCode())
                .isEqualTo("UNAUTHORIZED");
    }

    @Test
    void status_rejects_an_unresolved_tenant() {
        when(tenantContext.getTenantId()).thenReturn(null);

        assertThatThrownBy(() -> controller.status(authentication))
                .isInstanceOf(BusinessException.class)
                .extracting(t -> ((BusinessException) t).getErrorCode())
                .isEqualTo("INVALID_REQUEST");
    }

    @Test
    void rejects_missing_tenant_context() {
        when(tenantContext.getTenantId()).thenReturn(null);
        assertThatThrownBy(() -> controller.initiateHandoff(null, null, authentication))
                .isInstanceOf(BusinessException.class)
                .extracting(t -> ((BusinessException) t).getErrorCode())
                .isEqualTo("INVALID_REQUEST");
    }
}

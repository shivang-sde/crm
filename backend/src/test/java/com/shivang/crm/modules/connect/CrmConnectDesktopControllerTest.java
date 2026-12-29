package com.shivang.crm.modules.connect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import java.util.Map;
import java.util.UUID;

import jakarta.servlet.http.HttpServletResponse;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.security.core.Authentication;

import com.shivang.crm.modules.auth.security.TenantContext;
import com.shivang.crm.shared.exception.BusinessException;

@ExtendWith(MockitoExtension.class)
@org.mockito.junit.jupiter.MockitoSettings(strictness = org.mockito.quality.Strictness.LENIENT)
class CrmConnectDesktopControllerTest {

    @Mock
    private CrmConnectDesktopClient desktopClient;

    @Mock
    private CrmConnectHandoffService handoffService;

    @Mock
    private TenantContext tenantContext;

    @Mock
    private Authentication authentication;

    @Mock
    private HttpServletResponse response;

    private CrmConnectDesktopController controller;
    private UUID tenantId;
    private UUID userId;

    @BeforeEach
    void setUp() {
        controller = new CrmConnectDesktopController(desktopClient, handoffService, tenantContext);
        tenantId = UUID.randomUUID();
        userId = UUID.randomUUID();
        when(tenantContext.getTenantId()).thenReturn(tenantId);
        when(authentication.getPrincipal()).thenReturn(userId.toString());
        when(authentication.isAuthenticated()).thenReturn(true);
    }

    @Test
    void beginRejectsMissing() {
        assertThatThrownBy(() -> controller.begin(Map.of(), response))
                .isInstanceOf(BusinessException.class)
                .extracting(t -> ((BusinessException) t).getErrorCode())
                .isEqualTo("INVALID_REQUEST");
    }

    @Test
    void beginReturnsBound() {
        when(desktopClient.verifyAttempt(any(), any())).thenReturn(Map.of("valid", true, "expiresInSeconds", 600));
        var res = controller.begin(Map.of("desktopAuth", "att1", "desktopState", "st1"), response);
        assertThat(res.getStatusCode().value()).isEqualTo(200);
    }

    @Test
    void authorizeRejectsUnauthenticated() {
        assertThatThrownBy(() -> controller.authorize(Map.of("userCode", "AAAA-BBBB"), null, null))
                .isInstanceOf(BusinessException.class)
                .extracting(t -> ((BusinessException) t).getErrorCode())
                .isEqualTo("UNAUTHORIZED");
    }

    @Test
    void authorizeRejectsInvalidBinding() {
        assertThatThrownBy(() -> controller.authorize(Map.of("userCode", "AAAA-BBBB"), "nope", authentication))
                .isInstanceOf(BusinessException.class)
                .extracting(t -> ((BusinessException) t).getErrorCode())
                .isEqualTo("INVALID_BINDING");
    }

    @Test
    void authorizeBlocksDifferentAccount() {
        when(desktopClient.verifyAttempt(any(), any())).thenReturn(Map.of("valid", true, "expiresInSeconds", 600));
        org.mockito.ArgumentCaptor<String> cookieCaptor = org.mockito.ArgumentCaptor.forClass(String.class);
        controller.begin(Map.of("desktopAuth", "att1", "desktopState", "st1"), response);
        verify(response).addHeader(eq("Set-Cookie"), cookieCaptor.capture());
        String preAuthId = cookieCaptor.getValue().split("crm_desktop_preauth=")[1].split(";")[0];

        controller.recordLoginBinding(preAuthId, userId.toString());

        UUID otherUser = UUID.randomUUID();
        when(authentication.getPrincipal()).thenReturn(otherUser.toString());

        assertThatThrownBy(() -> controller.authorize(Map.of("userCode", "AAAA-BBBB"), preAuthId, authentication))
                .isInstanceOf(BusinessException.class)
                .extracting(t -> ((BusinessException) t).getErrorCode())
                .isEqualTo("ACCOUNT_MISMATCH");
    }

    @Test
    void authorizeAllowsBoundAccount() {
        when(desktopClient.verifyAttempt(any(), any())).thenReturn(Map.of("valid", true, "expiresInSeconds", 600));
        org.mockito.ArgumentCaptor<String> cookieCaptor = org.mockito.ArgumentCaptor.forClass(String.class);
        controller.begin(Map.of("desktopAuth", "att1", "desktopState", "st1"), response);
        verify(response).addHeader(eq("Set-Cookie"), cookieCaptor.capture());
        String preAuthId = cookieCaptor.getValue().split("crm_desktop_preauth=")[1].split(";")[0];

        controller.recordLoginBinding(preAuthId, userId.toString());
        when(authentication.getPrincipal()).thenReturn(userId.toString());
        when(handoffService.issue(userId, tenantId)).thenReturn(
                new CrmSignedConnectHandoffToken("handoff-token", java.time.Instant.now().plusSeconds(300), UUID.randomUUID().toString()));
        when(desktopClient.complete(any(), any(), any(), any())).thenReturn(Map.of("code", "opaque-code"));

        var res = controller.authorize(Map.of("userCode", "AAAA-BBBB"), preAuthId, authentication);
        assertThat(res.getStatusCode().value()).isEqualTo(200);
    }
}

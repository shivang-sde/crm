package com.shivang.crm.modules.connect;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletResponse;

import com.shivang.crm.modules.auth.security.TenantContext;
import com.shivang.crm.shared.exception.BusinessException;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/v1/connect/desktop")
@RequiredArgsConstructor
public class CrmConnectDesktopController {

    private static class Binding {
        String attemptId;
        String state;
        Instant expiresAt;
        String boundUserId; // user that first authenticated after begin; null until login
    }

    private final ConcurrentHashMap<String, Binding> bindings = new ConcurrentHashMap<>();
    private final CrmConnectDesktopClient desktopClient;
    private final CrmConnectHandoffService handoffService;
    private final TenantContext tenantContext;

    private static final String COOKIE_NAME = "crm_desktop_preauth";

    @PostMapping("/begin")
    public ResponseEntity<Object> begin(@RequestBody Map<String, Object> body, HttpServletResponse response) {
        String attemptId = str(body.get("desktopAuth"));
        String state = str(body.get("desktopState"));
        if (attemptId == null || state == null) {
            throw new BusinessException("INVALID_REQUEST", "Missing desktop auth parameters.");
        }
        Map<String, Object> res;
        try {
            res = desktopClient.verifyAttempt(attemptId, state);
        } catch (CrmConnectDesktopClient.CrmConnectDesktopException ex) {
            throw new BusinessException("CONNECT_ERROR", ex.getCode());
        }
        if (!Boolean.TRUE.equals(res.get("valid"))) {
            throw new BusinessException("INVALID_ATTEMPT", "Desktop attempt is invalid or expired.");
        }
        String preAuthId = UUID.randomUUID().toString();
        Binding b = new Binding();
        b.attemptId = attemptId;
        b.state = state;
        b.expiresAt = Instant.now().plusSeconds(600);
        bindings.put(preAuthId, b);

        ResponseCookie cookie = ResponseCookie.from(COOKIE_NAME, preAuthId)
                .httpOnly(true).secure(true).path("/").maxAge(600).sameSite("Lax").build();
        response.addHeader("Set-Cookie", cookie.toString());

        long expires = 600;
        Object e = res.get("expiresInSeconds");
        if (e instanceof Number) expires = ((Number) e).longValue();
        return ResponseEntity.ok(Map.of("bound", true, "expiresInSeconds", expires));
    }

    @PostMapping("/authorize")
    public ResponseEntity<Object> authorize(@RequestBody Map<String, Object> body,
                                            @CookieValue(value = COOKIE_NAME, required = false) String preAuthId,
                                            org.springframework.security.core.Authentication authentication) {
        if (authentication == null || authentication.getPrincipal() == null) {
            throw new BusinessException("UNAUTHORIZED", "Authentication is required.");
        }
        String userCode = str(body.get("userCode"));
        if (preAuthId == null || userCode == null) {
            throw new BusinessException("INVALID_REQUEST", "Missing binding or user code.");
        }
        Binding b = bindings.get(preAuthId);
        if (b == null || b.expiresAt.isBefore(Instant.now())) {
            throw new BusinessException("INVALID_BINDING", "Desktop binding expired or invalid.");
        }

        UUID userId;
        try {
            userId = UUID.fromString(authentication.getPrincipal().toString());
        } catch (Exception e) {
            throw new BusinessException("INVALID_REQUEST", "Invalid principal.");
        }
        UUID tenantId = tenantContext != null ? tenantContext.getTenantId() : null;
        if (tenantId == null) {
            throw new BusinessException("INVALID_REQUEST", "No resolved tenant.");
        }

        // Prevent a different account from approving an attempt bound to another.
        if (b.boundUserId != null && !b.boundUserId.equals(userId.toString())) {
            throw new BusinessException("ACCOUNT_MISMATCH", "Desktop binding belongs to a different account.");
        }

        var signed = handoffService.issue(userId, tenantId);
        String handoffToken = signed.token();
        Map<String, Object> res;
        try {
            res = desktopClient.complete(b.attemptId, b.state, userCode, handoffToken);
        } catch (CrmConnectDesktopClient.CrmConnectDesktopException ex) {
            throw new BusinessException("CONNECT_ERROR", ex.getCode());
        }
        String code = (String) res.get("code");
        if (code == null) {
            throw new BusinessException("CONNECT_ERROR", "No code returned.");
        }
        String callbackUrl = "allatone-connect://auth/callback?code=" + code + "&state=" + b.state;
        bindings.remove(preAuthId);
        return ResponseEntity.ok(Map.of("callbackUrl", callbackUrl));
    }

    /**
     * Record the account that authenticated while a desktop pre-auth binding was
     * present. The first account to log in wins; later accounts cannot overwrite
     * it, which prevents a different account from approving the same attempt.
     */
    public void recordLoginBinding(HttpServletRequest request, String userId) {
        String preAuthId = readCookie(request, COOKIE_NAME);
        if (preAuthId == null || userId == null) return;
        Binding b = bindings.get(preAuthId);
        if (b == null || b.expiresAt.isBefore(Instant.now())) return;
        if (b.boundUserId == null) {
            b.boundUserId = userId;
        }
    }

    public void recordLoginBinding(String preAuthId, String userId) {
        if (preAuthId == null || userId == null) return;
        Binding b = bindings.get(preAuthId);
        if (b == null || b.expiresAt.isBefore(Instant.now())) return;
        if (b.boundUserId == null) {
            b.boundUserId = userId;
        }
    }

    public void clearBinding(HttpServletRequest request, HttpServletResponse response) {
        String preAuthId = readCookie(request, COOKIE_NAME);
        if (preAuthId != null) {
            bindings.remove(preAuthId);
        }
        ResponseCookie cookie = ResponseCookie.from(COOKIE_NAME, "")
                .httpOnly(true).secure(true).path("/").maxAge(0).sameSite("Lax").build();
        response.addHeader("Set-Cookie", cookie.toString());
    }

    private String readCookie(HttpServletRequest request, String name) {
        if (request == null || request.getCookies() == null) return null;
        for (Cookie c : request.getCookies()) {
            if (name.equals(c.getName())) return c.getValue();
        }
        return null;
    }

    private static String str(Object o) {
        if (o == null) return null;
        String s = String.valueOf(o).trim();
        return s.isEmpty() ? null : s;
    }
}

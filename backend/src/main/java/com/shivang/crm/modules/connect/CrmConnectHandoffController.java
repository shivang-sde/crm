package com.shivang.crm.modules.connect;

import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.shivang.crm.modules.auth.security.TenantContext;
import com.shivang.crm.shared.exception.BusinessException;
import com.shivang.crm.shared.dto.ApiResponse;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/v1/connect")
@RequiredArgsConstructor
public class CrmConnectHandoffController {

    private final CrmConnectHandoffService handoffService;
    private final CrmConnectIntegrationStatusService statusService;
    private final TenantContext tenantContext;

    @PostMapping("/handoff")
    public ResponseEntity<Object> initiateHandoff(
            @RequestParam(value = "userId", required = false) String userIdParam,
            @RequestParam(value = "tenantId", required = false) String tenantIdParam,
            Authentication authentication) {

        if (authentication == null || authentication.getPrincipal() == null) {
            throw new BusinessException("UNAUTHORIZED", "Authentication is required for Connect handoff.");
        }

        // Authenticated principal is authoritative. TenantContext is server-resolved by the filter.
        String authenticatedUserId = authentication.getPrincipal().toString();
        UUID authenticatedTenantId = (tenantContext != null) ? tenantContext.getTenantId() : null;

        UUID userId = parseUuid(authenticatedUserId);
        UUID tenantId = authenticatedTenantId;

        if (userId == null) {
            throw new BusinessException("INVALID_REQUEST", "Authenticated principal has no valid user identifier.");
        }
        if (tenantId == null) {
            throw new BusinessException("INVALID_REQUEST", "Authenticated principal has no resolved tenant.");
        }

        // Supplied identifiers can only confirm, never override.
        if (userIdParam != null && !userIdParam.isBlank()) {
            UUID supplied = parseUuid(userIdParam);
            if (supplied == null || !supplied.equals(userId)) {
                throw new BusinessException("IDENTITY_MISMATCH",
                        "The supplied userId does not match the authenticated CRM principal.");
            }
        }
        if (tenantIdParam != null && !tenantIdParam.isBlank()) {
            UUID supplied = parseUuid(tenantIdParam);
            if (supplied == null || !supplied.equals(tenantId)) {
                throw new BusinessException("IDENTITY_MISMATCH",
                        "The supplied tenantId does not match the authenticated CRM tenant.");
            }
        }

        CrmSignedConnectHandoffToken signed = handoffService.issue(userId, tenantId);

        return ResponseEntity.ok().body(ApiResponse.success(signed));
    }

    /**
     * Read-only integration status for the signed-in CRM user. It reports the
     * same eligibility the handoff issue would apply, and never key material.
     */
    @GetMapping("/status")
    public ResponseEntity<Object> status(Authentication authentication) {
        if (authentication == null || authentication.getPrincipal() == null) {
            throw new BusinessException("UNAUTHORIZED", "Authentication is required for Connect status.");
        }

        UUID userId = parseUuid(authentication.getPrincipal().toString());
        UUID tenantId = (tenantContext != null) ? tenantContext.getTenantId() : null;
        if (userId == null || tenantId == null) {
            throw new BusinessException("INVALID_REQUEST", "Authenticated principal has no resolved tenant.");
        }

        return ResponseEntity.ok().body(ApiResponse.success(statusService.status(userId, tenantId)));
    }

    private static UUID parseUuid(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return UUID.fromString(value.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}

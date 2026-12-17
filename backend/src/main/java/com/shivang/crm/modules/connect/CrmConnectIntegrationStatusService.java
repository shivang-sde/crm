package com.shivang.crm.modules.connect;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.shivang.crm.modules.auth.repository.UserRepository;
import com.shivang.crm.modules.tenant.repository.TenantRepository;

import lombok.RequiredArgsConstructor;

/**
 * Read-only status for the CRM integration screens.
 *
 * The rules follow {@link CrmConnectHandoffService#issue} — the same tenant
 * lookup, the same active flags and the same optional signer — plus a soft-delete
 * check, so this can only ever be stricter than the issue path. A screen can
 * therefore never report "available" for a handoff that would be refused.
 */
@Service
@RequiredArgsConstructor
public class CrmConnectIntegrationStatusService {

    public static final String CAPABILITY_AVAILABLE = "available";
    public static final String CAPABILITY_EXTERNAL = "external";
    public static final String CAPABILITY_NOT_IMPLEMENTED = "not_implemented";
    public static final String CAPABILITY_PENDING_DECISION = "pending_decision";

    static final String BLOCKER_SIGNING_UNAVAILABLE = "SIGNING_UNAVAILABLE";
    static final String BLOCKER_PRINCIPAL_INELIGIBLE = "PRINCIPAL_INELIGIBLE";
    static final String BLOCKER_NO_TENANT_CONTEXT = "INVALID_REQUEST";

    private final UserRepository userRepository;
    private final TenantRepository tenantRepository;
    private final Optional<CrmConnectHandoffTokenSigner> tokenSigner;

    public CrmConnectIntegrationStatus status(UUID userId, UUID tenantId) {
        boolean signingConfigured = tokenSigner.isPresent();
        boolean tenantResolved = userId != null && tenantId != null;

        boolean userEligible = false;
        if (tenantResolved) {
            var user = userRepository.findByIdAndTenantIdAndDeletedFalse(userId, tenantId).orElse(null);
            userEligible = user != null && Boolean.TRUE.equals(user.getIsActive());
        }

        boolean tenantEligible = false;
        if (tenantId != null) {
            var tenant = tenantRepository.findById(tenantId).orElse(null);
            tenantEligible = tenant != null && Boolean.TRUE.equals(tenant.getIsActive());
        }

        String blocker = null;
        if (!tenantResolved) {
            blocker = BLOCKER_NO_TENANT_CONTEXT;
        } else if (!signingConfigured) {
            blocker = BLOCKER_SIGNING_UNAVAILABLE;
        } else if (!userEligible || !tenantEligible) {
            blocker = BLOCKER_PRINCIPAL_INELIGIBLE;
        }

        boolean handoffAvailable = blocker == null;

        Map<String, String> capabilities = new LinkedHashMap<>();
        capabilities.put("handoffIssuance", signingConfigured ? CAPABILITY_AVAILABLE : CAPABILITY_NOT_IMPLEMENTED);
        // Connect checks these; the CRM cannot observe their state and must not guess one.
        capabilities.put("handoffExchange", CAPABILITY_EXTERNAL);
        capabilities.put("directoryIngestion", CAPABILITY_EXTERNAL);
        // E.8: CRM now runs a real directory exporter using a dedicated, hashed,
        // scoped directory-read API key (X-CRM-Directory-Key).
        capabilities.put("directoryExporter", CAPABILITY_AVAILABLE);
        capabilities.put("serviceAuthentication", CAPABILITY_AVAILABLE);
        capabilities.put("identityVerification", CAPABILITY_PENDING_DECISION);
        capabilities.put("workspaceMembershipProvisioning", CAPABILITY_PENDING_DECISION);

        List<String> pendingDecisions = List.of(
                "Signing-key distribution and the trust store that Connect keeps are not managed here.",
                "Signing-key rotation, overlap and emergency revocation are not implemented.",
                "CRM user eligibility and identity-verification policy are not approved.",
                "Tenant-to-workspace and membership provisioning policy are not approved.");

        return new CrmConnectIntegrationStatus(
                signingConfigured,
                tenantResolved,
                userEligible,
                tenantEligible,
                handoffAvailable,
                blocker,
                Collections.unmodifiableMap(capabilities),
                pendingDecisions);
    }
}

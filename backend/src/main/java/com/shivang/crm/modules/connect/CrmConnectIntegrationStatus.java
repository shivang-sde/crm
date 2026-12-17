package com.shivang.crm.modules.connect;

import java.util.List;
import java.util.Map;

/**
 * What the CRM can truthfully say about its Connect integration.
 *
 * It deliberately reports only facts this application can establish: whether a
 * signing key is loaded, whether the signed-in principal and its tenant are
 * eligible for a handoff, and which capabilities exist or are still open
 * decisions. It never contains key material, a key path, a token or anything
 * about Connect's own configuration, which the CRM cannot see.
 *
 * {@code handoffAvailable} describes this request's eligibility, not a promise
 * that a Connect exchange will succeed: identity verification, the workspace
 * link and the membership are all checked by Connect at exchange time.
 */
public record CrmConnectIntegrationStatus(
        boolean signingConfigured,
        boolean tenantResolved,
        boolean userEligible,
        boolean tenantEligible,
        boolean handoffAvailable,
        String blocker,
        Map<String, String> capabilities,
        List<String> pendingDecisions) {
}

package com.shivang.crm.modules.meeting.connect;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.boot.context.properties.ConfigurationProperties;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import com.shivang.crm.shared.exception.BusinessException;

/**
 * Backend-only configuration for the CRM-to-Connect service credential
 * (Phase 5.4).
 *
 * Credentials live in the environment, never in code, the database, a URL
 * or the frontend. The value is a JSON object from tenant id to credential:
 *
 *   CONNECT_MEETING_CREDENTIALS={"<crm-tenant-uuid>":"sck_crm_............<secret>"}
 *
 * Each credential is tenant-bound in Connect, so no tenant header is sent and
 * the tenant in Connect is whatever the credential says. The CRM tenant id
 * used as the map key must be the same string registered for that tenant in
 * Connect (source_tenants), or Connect answers TENANT_NOT_MAPPED and the
 * meeting is marked SYNC_FAILED. The value is never logged.
 *
 * Fail closed: a missing tenant entry or a malformed credential raises
 * CONNECT_NOT_CONFIGURED and the operation stops. There is no fallback.
 */
@ConfigurationProperties(prefix = "connect.meetings")
public class ConnectMeetingProperties {

    // sck_crm_<12 hex>.<secret>: the public key id form from the contract.
    private static final Pattern CREDENTIAL_SHAPE = Pattern.compile("^sck_crm_[0-9a-f]{12}\\.[A-Za-z0-9_-]{20,}$");

    private String baseUrl = "https://connect.sellspark.in";
    private String credentialsJson = "";
    private String defaultTimezone = "Asia/Kolkata";

    private transient Map<UUID, String> parsed;

    public String getBaseUrl() { return baseUrl; }
    public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
    public String getCredentialsJson() { return credentialsJson; }
    public void setCredentialsJson(String credentialsJson) { this.credentialsJson = credentialsJson; this.parsed = null; }
    public String getDefaultTimezone() { return defaultTimezone; }
    public void setDefaultTimezone(String defaultTimezone) { this.defaultTimezone = defaultTimezone; }

    public boolean hasCredentialFor(UUID tenantId) {
        return tenantId != null && credentials().containsKey(tenantId);
    }

    /**
     * The credential for one tenant. Throws CONNECT_NOT_CONFIGURED when it is
     * absent or malformed. The returned value must never be logged.
     */
    public String credentialFor(UUID tenantId) {
        if (tenantId == null) {
            throw new BusinessException("CONNECT_NOT_CONFIGURED", "No CRM tenant is set for this request.");
        }
        String credential = credentials().get(tenantId);
        if (credential == null) {
            throw new BusinessException("CONNECT_NOT_CONFIGURED",
                    "Connect meetings are not configured for this organisation. Ask an administrator.");
        }
        if (!CREDENTIAL_SHAPE.matcher(credential).matches()) {
            throw new BusinessException("CONNECT_NOT_CONFIGURED",
                    "Connect meetings credential for this organisation is invalid. Ask an administrator.");
        }
        return credential;
    }

    private Map<UUID, String> credentials() {
        if (parsed != null) {
            return parsed;
        }
        if (credentialsJson == null || credentialsJson.isBlank()) {
            parsed = Map.of();
            return parsed;
        }
        try {
            Map<String, String> raw = new ObjectMapper()
                    .readValue(credentialsJson, new TypeReference<Map<String, String>>() { });
            Map<UUID, String> out = new LinkedHashMap<>();
            for (Map.Entry<String, String> e : raw.entrySet()) {
                try {
                    out.put(UUID.fromString(e.getKey().trim()), e.getValue() == null ? "" : e.getValue().trim());
                } catch (IllegalArgumentException ignored) {
                    // A bad key must never become a usable credential. Skip it;
                    // calls for that tenant then fail closed as not configured.
                }
            }
            parsed = Collections.unmodifiableMap(out);
        } catch (Exception ex) {
            // Do not include the value or the parse detail: it would leak config.
            throw new BusinessException("CONNECT_NOT_CONFIGURED",
                    "Connect meetings credential configuration is invalid. Ask an administrator.");
        }
        return parsed;
    }
}

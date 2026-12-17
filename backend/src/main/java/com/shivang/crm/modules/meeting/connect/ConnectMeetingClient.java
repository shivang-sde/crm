package com.shivang.crm.modules.meeting.connect;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.shivang.crm.shared.exception.BusinessException;

import lombok.extern.slf4j.Slf4j;

/**
 * Small RestClient for the Connect service meeting API (contract revision 1.2,
 * Phase 5.4).
 *
 * Rules kept here:
 *   - the credential goes in one header only, is never put in a URL and is
 *     never logged (error text is scrubbed before it can reach a message);
 *   - redirects are never followed, so a credential cannot be forwarded to a
 *     second origin;
 *   - request and response sizes are bounded, matching app.outbound-http;
 *   - a Connect failure becomes a {@link ConnectApiException} carrying the
 *     HTTP status, the stable Connect code and the safe Connect message.
 *     Callers decide whether that rolls back (cancel), is stored as
 *     SYNC_FAILED (create, update) or stops a poller batch (events).
 *
 * This client never asks for and never receives a LiveKit token. Connect
 * forbids that in the contract, and CRM must not issue participant tokens.
 */
@Slf4j
@Component
public class ConnectMeetingClient {

    public static final String CREDENTIAL_HEADER = "X-Connect-Service-Credential";
    private static final int MAX_RESPONSE_BYTES = 1_048_576;

    private final ConnectMeetingProperties properties;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;

    @Autowired
    public ConnectMeetingClient(
            ConnectMeetingProperties properties,
            ObjectMapper objectMapper,
            @Value("${app.outbound-http.connect-timeout-ms:5000}") int connectTimeoutMs,
            @Value("${app.outbound-http.read-timeout-ms:10000}") int readTimeoutMs) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        HttpClient httpClient = HttpClient.newBuilder()
                // Connect is served over plain HTTP/1.1 by Node; the JDK
                // default HTTP/2 upgrade against such a server receives no
                // response bytes (on-prem HTTP), so pin HTTP/1.1.
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofMillis(Math.max(250, connectTimeoutMs)))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(Math.max(250, readTimeoutMs)));
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    /** Test and wiring constructor with an injected RestClient. */
    ConnectMeetingClient(ConnectMeetingProperties properties, ObjectMapper objectMapper, RestClient restClient) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.restClient = restClient;
    }

    // ── Meeting payloads ─────────────────────────────────────────────────────

    public record CreateMeetingRequest(
            String externalMeetingRef,
            String sourceUserId,
            String title,
            String description,
            String startsAt,
            Integer durationMin,
            String timezone,
            Boolean allowGuests,
            Boolean waitingRoom) { }

    public record MeetingData(
            String externalMeetingRef,
            String sourceSystem,
            String sourceTenantId,
            String connectMeetingId,
            String meetingCode,
            String workspaceId,
            String title,
            String description,
            String status,
            String startsAt,
            Integer durationMin,
            String timezone,
            Boolean allowGuests,
            Boolean waitingRoom,
            String joinUrl,
            String createdBySourceUserId,
            Integer version) { }

    public record UpdateMeetingRequest(
            String sourceUserId,
            String onBehalfOfSourceUserId,
            String title,
            String description,
            String startsAt,
            Integer durationMin,
            String timezone,
            Boolean allowGuests,
            Boolean waitingRoom,
            Integer expectedVersion) { }

    public record InvitationData(
            String externalInvitationRef,
            String participantKind,
            String status,
            String connectInvitationId,
            String externalMeetingRef,
            String connectMeetingId,
            String joinUrl,
            String createdAt) { }

    public record MeetingEvent(
            String eventId,
            Long seq,
            String type,
            Integer schemaVersion,
            String externalMeetingRef,
            String connectMeetingId,
            String sourceSystem,
            String sourceTenantId,
            String meetingStatus,
            String occurredAt,
            String acknowledgedAt) { }

    public record EventsPage(java.util.List<MeetingEvent> events, Long nextCursor, Boolean hasMore) { }

    // ── Calls ────────────────────────────────────────────────────────────────

    public MeetingData createMeeting(UUID tenantId, CreateMeetingRequest request) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("externalMeetingRef", request.externalMeetingRef());
        body.put("sourceUserId", request.sourceUserId());
        body.put("title", request.title());
        if (request.description() != null) body.put("description", request.description());
        if (request.startsAt() != null) body.put("startsAt", request.startsAt());
        if (request.durationMin() != null) body.put("durationMin", request.durationMin());
        if (request.timezone() != null) body.put("timezone", request.timezone());
        if (request.allowGuests() != null) body.put("allowGuests", request.allowGuests());
        if (request.waitingRoom() != null) body.put("waitingRoom", request.waitingRoom());
        JsonNode data = call(tenantId, HttpMethod.POST, "/api/service/v1/meetings", body, null);
        return toMeeting(data);
    }

    public MeetingData getMeeting(UUID tenantId, String externalRef) {
        JsonNode data = call(tenantId, HttpMethod.GET, meetingPath(externalRef), null, null);
        return toMeeting(data);
    }

    public MeetingData updateMeeting(UUID tenantId, String externalRef, UpdateMeetingRequest request) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("sourceUserId", request.sourceUserId());
        if (request.onBehalfOfSourceUserId() != null && !request.onBehalfOfSourceUserId().isBlank()
                && !request.onBehalfOfSourceUserId().equals(request.sourceUserId())) {
            body.put("onBehalfOfSourceUserId", request.onBehalfOfSourceUserId());
        }
        if (request.title() != null) body.put("title", request.title());
        if (request.description() != null) body.put("description", request.description());
        if (request.startsAt() != null) body.put("startsAt", request.startsAt());
        if (request.durationMin() != null) body.put("durationMin", request.durationMin());
        if (request.timezone() != null) body.put("timezone", request.timezone());
        if (request.allowGuests() != null) body.put("allowGuests", request.allowGuests());
        if (request.waitingRoom() != null) body.put("waitingRoom", request.waitingRoom());
        if (request.expectedVersion() != null) body.put("expectedVersion", request.expectedVersion());
        JsonNode root = callRoot(tenantId, HttpMethod.PATCH, meetingPath(externalRef), body, null);
        JsonNode data = root.path("data").path("meeting");
        if (data.isMissingNode() || data.isNull()) {
            throw new ConnectApiException(502, "CONNECT_BAD_RESPONSE", "Connect did not return the updated meeting.");
        }
        return toMeeting(data);
    }

    /**
     * Cancel a meeting in Connect. {@code sourceUserId} is the creator;
     * {@code onBehalfOfSourceUserId} is the acting CRM user and is sent only
     * when different (CRM delegation, contract revision 1.3). A repeated
     * cancel is a success in Connect.
     */
    public MeetingData cancelMeeting(UUID tenantId, String externalRef, String sourceUserId, String onBehalfOfSourceUserId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("sourceUserId", sourceUserId);
        if (onBehalfOfSourceUserId != null && !onBehalfOfSourceUserId.isBlank()
                && !onBehalfOfSourceUserId.equals(sourceUserId)) {
            body.put("onBehalfOfSourceUserId", onBehalfOfSourceUserId);
        }
        JsonNode data = call(tenantId, HttpMethod.POST, meetingPath(externalRef) + "/cancel", body, null);
        return toMeeting(data);
    }

    public InvitationData invite(UUID tenantId, String externalRef, Map<String, Object> body) {
        JsonNode data = call(tenantId, HttpMethod.POST, meetingPath(externalRef) + "/invitations", body, null);
        return toInvitation(data);
    }

    public InvitationData revokeInvitation(UUID tenantId, String externalRef, String invitationRef,
            String sourceUserId, String onBehalfOfSourceUserId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("sourceUserId", sourceUserId);
        if (onBehalfOfSourceUserId != null && !onBehalfOfSourceUserId.isBlank()
                && !onBehalfOfSourceUserId.equals(sourceUserId)) {
            body.put("onBehalfOfSourceUserId", onBehalfOfSourceUserId);
        }
        JsonNode data = call(tenantId, HttpMethod.DELETE,
                meetingPath(externalRef) + "/invitations/" + invitationRef, body, null);
        return toInvitation(data.path("invitation"));
    }

    public EventsPage listEvents(UUID tenantId, long cursor, int limit) {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("cursor", String.valueOf(cursor));
        query.put("limit", String.valueOf(limit));
        JsonNode data = call(tenantId, HttpMethod.GET, "/api/service/v1/meetings/events", null, query);
        java.util.List<MeetingEvent> events = new java.util.ArrayList<>();
        JsonNode arr = data.path("events");
        if (arr.isArray()) {
            for (JsonNode e : arr) {
                events.add(toEvent(e));
            }
        }
        Long next = data.path("nextCursor").isNumber() ? data.path("nextCursor").asLong() : cursor;
        Boolean more = data.path("hasMore").isBoolean() ? data.path("hasMore").asBoolean() : false;
        return new EventsPage(events, next, more);
    }

    public void acknowledgeEvent(UUID tenantId, String eventId) {
        call(tenantId, HttpMethod.POST, "/api/service/v1/meetings/events/" + eventId + "/ack", Map.of(), null);
    }

    // ── Transport ────────────────────────────────────────────────────────────

    private JsonNode call(UUID tenantId, HttpMethod method, String path, Object body, Map<String, String> query) {
        return callRoot(tenantId, method, path, body, query).path("data");
    }

    private JsonNode callRoot(UUID tenantId, HttpMethod method, String path, Object body, Map<String, String> query) {
        String base = properties.getBaseUrl() == null ? "" : properties.getBaseUrl().trim().replaceAll("/+$", "");
        if (base.isBlank()) {
            throw new BusinessException("CONNECT_NOT_CONFIGURED",
                    "Connect meetings are not configured. Ask an administrator.");
        }
        String credential = properties.credentialFor(tenantId);
        URI uri = UriComponentsBuilder.fromUriString(base + path)
                .queryParams(query == null ? new org.springframework.util.LinkedMultiValueMap<>() : toMulti(query))
                .build(true)
                .toUri();
        final byte[] requestBody;
        try {
            requestBody = body == null ? new byte[0] : objectMapper.writeValueAsBytes(body);
        } catch (Exception ex) {
            throw new BusinessException("CONNECT_REQUEST_INVALID", "The Connect request could not be prepared.");
        }
        final int[] status = new int[1];
        final byte[] responseBody;
        try {
            responseBody = restClient.method(method)
                    .uri(uri)
                    .header(CREDENTIAL_HEADER, credential)
                    .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                    .headers(h -> { if (requestBody.length > 0) h.setContentType(MediaType.APPLICATION_JSON); })
                    .body(requestBody)
                    .exchange((req, res) -> {
                        status[0] = res.getStatusCode().value();
                        return readBounded(res.getBody());
                    });
        } catch (ConnectApiException e) {
            throw e;
        } catch (Exception ex) {
            // Network, timeout or protocol failure. The outcome is unknown for
            // a create; the caller keeps the same external ref so a retry is
            // an exact replay in Connect and cannot create a second meeting.
            log.warn("Connect meeting call failed for tenant {} ({} {}): {} {}",
                    tenantId, method, path, ex.getClass().getSimpleName(), ex.getMessage());
            throw new ConnectApiException(0, "CONNECT_UNREACHABLE",
                    "Could not reach Connect. Check that Connect is running, then retry.");
        }
        JsonNode root = parse(responseBody);
        if (status[0] < 200 || status[0] >= 300) {
            throw toApiException(status[0], root, credential);
        }
        return root;
    }

    private org.springframework.util.MultiValueMap<String, String> toMulti(Map<String, String> query) {
        org.springframework.util.LinkedMultiValueMap<String, String> map = new org.springframework.util.LinkedMultiValueMap<>();
        query.forEach(map::add);
        return map;
    }

    private byte[] readBounded(InputStream input) throws java.io.IOException {
        if (input == null) return new byte[0];
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        int total = 0;
        while ((read = input.read(buffer)) >= 0) {
            total += read;
            if (total > MAX_RESPONSE_BYTES) {
                throw new IllegalStateException("Connect response too large");
            }
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    private JsonNode parse(byte[] body) {
        if (body == null || body.length == 0) {
            return objectMapper.createObjectNode();
        }
        try {
            return objectMapper.readTree(body);
        } catch (Exception ex) {
            return objectMapper.createObjectNode();
        }
    }

    private ConnectApiException toApiException(int status, JsonNode root, String credential) {
        String code = text(root, "code");
        String message = text(root, "message");
        if (code == null || code.isBlank()) {
            code = "CONNECT_ERROR_" + status;
        }
        String safe = scrub(message == null || message.isBlank() ? "Connect rejected the request." : message, credential);
        if (safe.length() > 512) {
            safe = safe.substring(0, 512);
        }
        log.warn("Connect meeting call failed status={} code={}", status, code);
        return new ConnectApiException(status, code, safe);
    }

    /** Defensive scrub: a credential must never appear in a stored error. */
    static String scrub(String value, String credential) {
        if (value == null) return "";
        String out = value;
        if (credential != null && credential.length() >= 8 && out.contains(credential)) {
            out = out.replace(credential, "***");
        }
        // Even a mistakenly echoed key id shape is removed from stored errors.
        return out.replaceAll("sck_(crm|hrms)_[0-9a-f]{12}(\\.[A-Za-z0-9_-]+)?", "***");
    }

    private String meetingPath(String externalRef) {
        // externalMeetingRef is server-generated (CRM-MEET-<uuid>) or stored,
        // never user input, and matches the Connect ref alphabet. Encode any
        // other character defensively.
        String safe = externalRef == null ? "" : externalRef.replaceAll("[^A-Za-z0-9._:-]", "_");
        return "/api/service/v1/meetings/" + safe;
    }

    private MeetingData toMeeting(JsonNode d) {
        if (d == null || d.isMissingNode() || d.isNull()) {
            throw new ConnectApiException(502, "CONNECT_BAD_RESPONSE", "Connect did not return a meeting.");
        }
        return new MeetingData(
                text(d, "externalMeetingRef"), text(d, "sourceSystem"), text(d, "sourceTenantId"),
                text(d, "connectMeetingId"), text(d, "meetingCode"), text(d, "workspaceId"),
                text(d, "title"), text(d, "description"), text(d, "status"),
                text(d, "startsAt"),
                d.path("durationMin").isNumber() ? d.path("durationMin").asInt() : null,
                text(d, "timezone"),
                boolOrNull(d, "allowGuests"), boolOrNull(d, "waitingRoom"),
                text(d, "joinUrl"), text(d, "createdBySourceUserId"),
                d.path("version").isNumber() ? d.path("version").asInt() : null);
    }

    private InvitationData toInvitation(JsonNode d) {
        if (d == null || d.isMissingNode() || d.isNull()) {
            throw new ConnectApiException(502, "CONNECT_BAD_RESPONSE", "Connect did not return the invitation.");
        }
        return new InvitationData(
                text(d, "externalInvitationRef"), text(d, "participantKind"), text(d, "status"),
                text(d, "connectInvitationId"), text(d, "externalMeetingRef"), text(d, "connectMeetingId"),
                text(d, "joinUrl"), text(d, "createdAt"));
    }

    private MeetingEvent toEvent(JsonNode e) {
        return new MeetingEvent(
                text(e, "eventId"),
                e.path("seq").isNumber() ? e.path("seq").asLong() : null,
                text(e, "type"),
                e.path("schemaVersion").isNumber() ? e.path("schemaVersion").asInt() : null,
                text(e, "externalMeetingRef"), text(e, "connectMeetingId"),
                text(e, "sourceSystem"), text(e, "sourceTenantId"), text(e, "meetingStatus"),
                text(e, "occurredAt"), text(e, "acknowledgedAt"));
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.path(field);
        return v.isMissingNode() || v.isNull() ? null : v.asText(null);
    }

    private static Boolean boolOrNull(JsonNode node, String field) {
        JsonNode v = node.path(field);
        return v.isBoolean() ? v.asBoolean() : null;
    }

    /** A failed Connect call with the stable code and a message safe to store and show. */
    public static class ConnectApiException extends BusinessException {
        private final int status;
        private final String connectCode;

        public ConnectApiException(int status, String connectCode, String message) {
            super("CONNECT_SYNC_FAILED", message);
            this.status = status;
            this.connectCode = connectCode;
        }

        public int getStatus() { return status; }
        public String getConnectCode() { return connectCode; }

        /** True when retrying the identical request is safe and may succeed. */
        public boolean isRetryable() {
            return status == 0 || status == 408 || status == 409 || status >= 500;
        }
    }
}

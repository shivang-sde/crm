package com.shivang.crm.modules.connect;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class CrmConnectDesktopClient {

    private static final Logger log = LoggerFactory.getLogger(CrmConnectDesktopClient.class);

    public static class CrmConnectDesktopException extends RuntimeException {
        private final String code;
        private final int status;

        public CrmConnectDesktopException(String code, int status) {
            super(code);
            this.code = code;
            this.status = status;
        }

        public String getCode() { return code; }
        public int getStatus() { return status; }
    }

    private final ConnectDesktopProperties properties;
    private final ObjectMapper objectMapper;
    private RestClient restClient;

    public boolean configured() {
        return properties != null && properties.configured();
    }

    private RestClient client() {
        if (restClient == null) {
            SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
            factory.setConnectTimeout(Duration.ofMillis(5000));
            factory.setReadTimeout(Duration.ofMillis(10000));
            restClient = RestClient.builder().requestFactory(factory).build();
        }
        return restClient;
    }

    private Map<String, Object> exchange(String method, String path, Map<String, Object> body) {
        if (!properties.configured()) {
            throw new CrmConnectDesktopException("CONNECT_NOT_CONFIGURED", 503);
        }
        String credential = properties.getCredential();
        String base = properties.getBaseUrl() == null ? "" : properties.getBaseUrl().trim().replaceAll("/+$", "");
        if (base.isBlank()) {
            throw new CrmConnectDesktopException("CONNECT_NOT_CONFIGURED", 503);
        }
        try {
            RestClient.RequestHeadersSpec<?> spec = switch (method) {
                case "GET" -> client().get().uri(base + path);
                case "POST" -> client().post().uri(base + path).contentType(MediaType.APPLICATION_JSON).body(body);
                default -> throw new IllegalStateException("unsupported method");
            };
            String json = spec.header("X-Connect-Service-Credential", credential)
                    .retrieve().body(String.class);
            if (json == null || json.isBlank()) return Map.of();
            Map<String, Object> parsed = objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {});
            Object data = parsed.get("data");
            if (data instanceof Map<?, ?> map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> typed = (Map<String, Object>) map;
                return typed;
            }
            return parsed;
        } catch (RestClientResponseException ex) {
            HttpStatusCode status = ex.getStatusCode();
            String code = parseCode(ex.getResponseBodyAsString());
            log.warn("crm connect-desktop call failed method={} status={} code={}", method, status.value(), code);
            throw new CrmConnectDesktopException(code, status.value());
        } catch (CrmConnectDesktopException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("crm connect-desktop call unavailable method={} errorType={}", method, ex.getClass().getSimpleName());
            throw new CrmConnectDesktopException("CONNECT_UNAVAILABLE", 503);
        }
    }

    private String parseCode(String body) {
        if (body == null || body.isBlank()) return "CONNECT_ERROR";
        try {
            Map<String, Object> parsed = objectMapper.readValue(body, new TypeReference<Map<String, Object>>() {});
            Object code = parsed.get("code");
            if (code != null && !String.valueOf(code).isBlank()) return String.valueOf(code);
        } catch (Exception ignored) {}
        return "CONNECT_ERROR";
    }

    public Map<String, Object> verifyAttempt(String attemptId, String state) {
        return exchange("POST", "/api/connect/desktop/verify-attempt",
                Map.of("attemptId", attemptId, "state", state, "source", "CRM"));
    }

    public Map<String, Object> complete(String attemptId, String state, String userCode, String handoffToken) {
        return exchange("POST", "/api/connect/desktop/complete",
                Map.of("attemptId", attemptId, "state", state, "userCode", userCode, "handoffToken", handoffToken));
    }
}

package com.shivang.crm.modules.acquisition.dto;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(name = "IntegrationDocumentationResponse", description = "Generated API documentation for an acquisition integration")
public class IntegrationDocumentationResponse {

    private UUID configId;
    private String integrationName;
    private String sourceType;
    private String endpointPath;
    private String endpointUrl;
    private String method;
    private String contentType;
    private String authentication;
    private List<String> requiredHeaderLines;
    private List<HeaderDoc> headers;

    private Map<String, Object> requestSchema;
    private List<FieldMappingDoc> fields;
    private Map<String, Object> requestExample;
    private String requestExampleJson;

    private Integer successStatusCode;
    private Map<String, Object> successResponseExample;
    private Map<String, Object> validationErrorExample;
    private List<ErrorDoc> errorResponses;

    private String duplicateBehavior;
    private String idempotency;
    private String rateLimit;
    private String retryPolicy;
    private String payloadLimit;
    private String curlExample;

    private boolean activationReady;
    private List<String> validationErrors;
    private List<String> notes;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class HeaderDoc {
        private String name;
        private String value;
        private boolean required;
        private String description;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class FieldMappingDoc {
        private String sourcePath;
        private String targetType;
        private String targetField;
        private String crmLabel;
        private String dataType;
        private boolean requiredInPayload;
        private boolean mappingRequired;
        private String transformType;
        private String description;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ErrorDoc {
        private int status;
        private String code;
        private String message;
        private String cause;
    }
}

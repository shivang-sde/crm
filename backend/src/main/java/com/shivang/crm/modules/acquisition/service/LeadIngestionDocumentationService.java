package com.shivang.crm.modules.acquisition.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.shivang.crm.modules.acquisition.config.LeadIngestionConfig;
import com.shivang.crm.modules.acquisition.config.LeadIngestionTransportType;
import com.shivang.crm.modules.acquisition.dto.IntegrationDocumentationResponse;
import com.shivang.crm.modules.acquisition.dto.IntegrationDocumentationResponse.ErrorDoc;
import com.shivang.crm.modules.acquisition.dto.IntegrationDocumentationResponse.FieldMappingDoc;
import com.shivang.crm.modules.acquisition.dto.IntegrationDocumentationResponse.HeaderDoc;
import com.shivang.crm.modules.acquisition.dto.LeadIngestionTargetField;
import com.shivang.crm.modules.acquisition.mapping.LeadIngestionFieldMapping;
import com.shivang.crm.modules.acquisition.mapping.LeadIngestionTargetType;
import com.shivang.crm.modules.acquisition.repository.LeadIngestionConfigRepository;
import com.shivang.crm.modules.acquisition.repository.LeadIngestionFieldMappingRepository;
import com.shivang.crm.shared.exception.BusinessException;

import lombok.RequiredArgsConstructor;
import tools.jackson.databind.ObjectMapper;

@Service
@RequiredArgsConstructor
public class LeadIngestionDocumentationService {

    private static final String DIRECT_INBOUND_PATH_PREFIX = "/api/v1/public/direct/";
    private static final String WEBHOOK_INBOUND_PATH_PREFIX = "/api/v1/public/acquisition/";

    private final LeadIngestionConfigRepository leadIngestionConfigRepository;
    private final LeadIngestionFieldMappingRepository leadIngestionFieldMappingRepository;
    private final LeadIngestionTargetFieldService leadIngestionTargetFieldService;
    private final LeadIngestionMappingService leadIngestionMappingService;
    private final ObjectMapper objectMapper;

    @Transactional(readOnly = true)
    public IntegrationDocumentationResponse getDocumentation(UUID tenantId, UUID configId, String baseUrl) {
        LeadIngestionConfig config = leadIngestionConfigRepository
            .findByIdAndTenantIdAndDeletedFalse(configId, tenantId)
            .orElseThrow(() -> new BusinessException("NOT_FOUND", "Ingestion config not found"));

        LeadIngestionTransportType type = config.getTransportType();
        if (type != LeadIngestionTransportType.API && type != LeadIngestionTransportType.WEBHOOK) {
            throw new BusinessException(
                "VALIDATION_ERROR",
                "Documentation is only available for Direct API and Webhook integrations");
        }
        if (config.getPublicKey() == null || config.getPublicKey().isBlank()) {
            throw new BusinessException("VALIDATION_ERROR", "Integration endpoint key is not generated yet");
        }

        boolean directApi = type == LeadIngestionTransportType.API;
        String path = (directApi ? DIRECT_INBOUND_PATH_PREFIX : WEBHOOK_INBOUND_PATH_PREFIX) + config.getPublicKey();
        String normalizedBase = baseUrl == null ? "" : baseUrl.replaceAll("/+$", "");
        String endpointUrl = normalizedBase + path;

        List<LeadIngestionFieldMapping> activeMappings = leadIngestionFieldMappingRepository
            .findByTenantIdAndIngestionConfigIdAndDeletedFalseOrderByDisplayOrderAscCreatedAtAsc(tenantId, configId)
            .stream()
            .filter(mapping -> Boolean.TRUE.equals(mapping.getActive()))
            .toList();

        Map<String, LeadIngestionTargetField> targetFieldByKey = new LinkedHashMap<>();
        for (LeadIngestionTargetField targetField : leadIngestionTargetFieldService.listTargetFields(tenantId)) {
            targetFieldByKey.put(
                key(targetField.getTargetType(), targetField.getFieldKey()),
                targetField);
        }

        List<FieldMappingDoc> fields = new ArrayList<>();
        Map<String, Object> requestExample = new LinkedHashMap<>();
        Map<String, Object> schemaProperties = new LinkedHashMap<>();
        List<String> schemaRequired = new ArrayList<>();

        for (LeadIngestionFieldMapping mapping : activeMappings) {
            String mapKey = key(mapping.getTargetType(), mapping.getTargetField());
            LeadIngestionTargetField target = targetFieldByKey.get(mapKey);
            String dataType = target != null && target.getDataType() != null
                ? target.getDataType().trim().toUpperCase(Locale.ROOT)
                : "STRING";
            boolean mappingRequired = Boolean.TRUE.equals(mapping.getRequired());
            boolean targetRequired = target != null && Boolean.TRUE.equals(target.getRequired());
            boolean hasDefault = mapping.getDefaultValue() != null && !mapping.getDefaultValue().isBlank();
            boolean requiredInPayload = (mappingRequired || targetRequired) && !hasDefault;

            String description = describeField(mapping, target, dataType);
            fields.add(FieldMappingDoc.builder()
                .sourcePath(mapping.getSourcePath())
                .targetType(mapping.getTargetType().name())
                .targetField(mapping.getTargetField())
                .crmLabel(target != null && target.getLabel() != null ? target.getLabel() : mapping.getTargetField())
                .dataType(dataType)
                .requiredInPayload(requiredInPayload)
                .mappingRequired(mappingRequired)
                .transformType(mapping.getTransformType() == null ? "NONE" : mapping.getTransformType().name())
                .description(description)
                .build());

            provideNestedProperty(
                schemaProperties,
                mapping.getSourcePath(),
                buildPropertySchema(dataType, mapping.getTargetField(), target),
                schemaRequired,
                requiredInPayload);

            Object exampleValue = hasDefault
                ? exampleFromDefault(mapping.getDefaultValue(), dataType)
                : exampleValue(mapping.getTargetType(), mapping.getTargetField(), dataType);
            putNestedValue(requestExample, mapping.getSourcePath(), exampleValue);
        }

        removeEmptyRequiredLists(schemaProperties);
        Map<String, Object> requestSchema = new LinkedHashMap<>();
        requestSchema.put("type", "object");
        requestSchema.put("properties", schemaProperties);
        if (!schemaRequired.isEmpty()) {
            requestSchema.put("required", schemaRequired);
        }

        List<HeaderDoc> headers = new ArrayList<>();
        headers.add(HeaderDoc.builder()
            .name("Content-Type")
            .value("application/json")
            .required(true)
            .description("Request body must be a JSON object.")
            .build());
        headers.add(HeaderDoc.builder()
            .name("Idempotency-Key")
            .value("<unique-id>")
            .required(false)
            .description("Optional. A repeated key returns the existing ingestion event instead of creating another lead.")
            .build());
        headers.add(HeaderDoc.builder()
            .name("x-external-event-id")
            .value("<external-id>")
            .required(false)
            .description("Optional. External event identifier. Also used for duplicate detection.")
            .build());

        List<String> requiredHeaderLines = List.of("Content-Type: application/json");

        String requestExampleJson = writePretty(requestExample);
        String compactJson = writeCompact(requestExample);
        String curlExample = "curl -X POST '" + endpointUrl + "' \\\n"
            + "  -H 'Content-Type: application/json' \\\n"
            + "  -H 'Idempotency-Key: <unique-id>' \\\n"
            + "  -d '" + escapeSingleQuotes(compactJson) + "'";

        Map<String, Object> successData = new LinkedHashMap<>();
        successData.put("eventId", "00000000-0000-0000-0000-000000000000");
        successData.put("status", "PROCESSED");
        successData.put("receivedAt", "2026-01-01T00:00:00Z");
        Map<String, Object> successResponseExample = new LinkedHashMap<>();
        successResponseExample.put("success", true);
        successResponseExample.put("data", successData);

        String missingName = "Required mapped value missing for target STANDARD_FIELD:firstName from sourcePath=<source-path>";
        Map<String, Object> validationError = new LinkedHashMap<>();
        validationError.put("code", "VALIDATION_ERROR");
        validationError.put("message", directApi
            ? "Direct API key is required"
            : "Webhook payload is required as a JSON object");
        Map<String, Object> validationErrorExample = new LinkedHashMap<>();
        validationErrorExample.put("success", false);
        validationErrorExample.put("error", validationError);

        List<ErrorDoc> errorResponses = List.of(
            ErrorDoc.builder()
                .status(400)
                .code("VALIDATION_ERROR")
                .message("Webhook payload is required as a JSON object")
                .cause("Empty body, invalid JSON, or body is not a JSON object.")
                .build(),
            ErrorDoc.builder()
                .status(400)
                .code("INGESTION_ENDPOINT_NOT_ACCEPTING")
                .message(directApi
                    ? "Direct API endpoint is not available"
                    : "Webhook endpoint is not available")
                .cause("The source is inactive, or the key belongs to a different transport type.")
                .build(),
            ErrorDoc.builder()
                .status(404)
                .code("NOT_FOUND")
                .message(directApi ? "Invalid direct API endpoint" : "Invalid webhook endpoint")
                .cause("The endpoint key does not match an active tenant source.")
                .build());

        List<String> activationErrors = leadIngestionMappingService.findActivationErrors(tenantId, configId);

        String authentication = directApi
            ? "Opaque public key in the endpoint path (the {publicKey} URL segment). No additional Authorization header is required."
            : "Opaque public key in the endpoint path (the {publicKey} URL segment). No HMAC or signature verification is implemented.";
        if (!directApi) {
            authentication += " Requests are accepted only for an active WEBHOOK source.";
        } else {
            authentication += " Requests are accepted only for an active API source.";
        }

        List<String> notes = new ArrayList<>();
        notes.add("Only active mapped fields are documented. Add or change mappings, then reopen this page to refresh the schema and examples.");
        notes.add("Mapped payload values are transformed, normalized and validated before a Lead is created.");
        notes.add("Field paths use dot notation (for example contact.firstName).");
        if (!directApi) {
            notes.add("Webhook and Direct API share the same mapping, validation, idempotency and lead creation pipeline. Only the endpoint path and transport eligibility differ.");
        }
        notes.add("Processing errors are returned with HTTP 202 and data.status REJECTED or FAILED; the error details are stored on the ingestion event.");
        notes.add("A mapped missing field that is marked required causes data.status REJECTED. " + missingName);

        return IntegrationDocumentationResponse.builder()
            .configId(config.getId())
            .integrationName(config.getName())
            .sourceType(type.name())
            .endpointPath(path)
            .endpointUrl(endpointUrl)
            .method("POST")
            .contentType("application/json")
            .authentication(authentication)
            .requiredHeaderLines(requiredHeaderLines)
            .headers(headers)
            .requestSchema(requestSchema)
            .fields(fields)
            .requestExample(requestExample)
            .requestExampleJson(requestExampleJson)
            .successStatusCode(202)
            .successResponseExample(successResponseExample)
            .validationErrorExample(validationErrorExample)
            .errorResponses(errorResponses)
            .duplicateBehavior("A duplicate request or duplicate Lead email/phone returns HTTP 202 with the existing event ID or data.status DUPLICATE. No second Lead is created.")
            .idempotency("Supported via Idempotency-Key or x-idempotency-key header, or externalEventId/eventId headers/body fields. Duplicate headers/fields are checked within the tenant and source.")
            .rateLimit("No application-level rate limit is configured.")
            .retryPolicy("No automatic inbound retry is implemented. Retrying with the same idempotency key is safe.")
            .payloadLimit("No explicit application payload-size limit is set for Direct API or Webhook ingestion. The body must be a JSON object.")
            .curlExample(curlExample)
            .activationReady(activationErrors.isEmpty())
            .validationErrors(activationErrors)
            .notes(notes)
            .build();
    }

    private String describeField(LeadIngestionFieldMapping mapping, LeadIngestionTargetField target, String dataType) {
        StringBuilder sb = new StringBuilder();
        sb.append(target != null && target.getLabel() != null ? target.getLabel() : mapping.getTargetField());
        sb.append(" (").append(dataType).append(")");
        if (mapping.getTransformType() != null
            && mapping.getTransformType() != com.shivang.crm.modules.acquisition.mapping.LeadIngestionTransformType.NONE) {
            sb.append(". Transform ").append(mapping.getTransformType().name());
        }
        if (mapping.getTransformConfig() != null && !mapping.getTransformConfig().isEmpty()) {
            sb.append(". Transform config: ").append(mapping.getTransformConfig());
        }
        if (mapping.getDefaultValue() != null && !mapping.getDefaultValue().isBlank()) {
            sb.append(". Default value: ").append(mapping.getDefaultValue());
        }
        if (mapping.getTargetType() == LeadIngestionTargetType.SYSTEM_FIELD) {
            sb.append(". Provide a tenant status/source name or UUID.");
        }
        return sb.toString();
    }

    private Map<String, Object> buildPropertySchema(
            String dataType,
            String targetField,
            LeadIngestionTargetField target) {
        Map<String, Object> schema = new LinkedHashMap<>();
        switch (dataType) {
            case "INTEGER" -> {
                schema.put("type", "integer");
                if ("score".equals(targetField)) {
                    schema.put("minimum", 0);
                    schema.put("maximum", 100);
                }
            }
            case "NUMBER" -> schema.put("type", "number");
            case "BOOLEAN" -> schema.put("type", "boolean");
            case "DATE" -> {
                schema.put("type", "string");
                schema.put("format", "date");
            }
            case "EMAIL" -> {
                schema.put("type", "string");
                schema.put("format", "email");
            }
            case "URL" -> {
                schema.put("type", "string");
                schema.put("format", "uri");
            }
            case "MULTISELECT" -> {
                schema.put("type", "array");
                schema.put("items", Map.of("type", "string"));
            }
            default -> schema.put("type", "string");
        }
        if (target != null && target.getLabel() != null) {
            schema.put("description", target.getLabel());
        }
        return schema;
    }

    private Object exampleValue(LeadIngestionTargetType targetType, String targetField, String dataType) {
        if (targetType == LeadIngestionTargetType.STANDARD_FIELD) {
            return switch (targetField) {
                case "firstName" -> "John";
                case "lastName" -> "Doe";
                case "email" -> "john.doe@example.com";
                case "phone" -> "+919876543210";
                case "company" -> "Acme Corp";
                case "score" -> 75;
                default -> defaultValueForType(dataType);
            };
        }
        if (targetType == LeadIngestionTargetType.SYSTEM_FIELD) {
            return switch (targetField) {
                case "status" -> "New";
                case "source" -> "Website";
                default -> "Sample";
            };
        }
        return defaultValueForType(dataType);
    }

    private Object defaultValueForType(String dataType) {
        return switch (dataType) {
            case "INTEGER", "NUMBER" -> 123;
            case "BOOLEAN" -> true;
            case "DATE" -> "2026-01-15";
            case "EMAIL" -> "customer@example.com";
            case "PHONE" -> "+919876543210";
            case "URL" -> "https://example.com";
            case "MULTISELECT" -> List.of("Option 1");
            default -> "Sample value";
        };
    }

    private Object exampleFromDefault(String value, String dataType) {
        try {
            if ("INTEGER".equals(dataType) || "NUMBER".equals(dataType)) {
                return new BigDecimal(value.trim());
            }
            if ("BOOLEAN".equals(dataType)) {
                return Boolean.parseBoolean(value.trim());
            }
            if ("MULTISELECT".equals(dataType)) {
                return List.of(value.split(",")).stream().map(String::trim).filter(s -> !s.isEmpty()).toList();
            }
        } catch (Exception ignored) {
            // Fall back to the literal configured value in the example.
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    private void provideNestedProperty(
            Map<String, Object> rootProperties,
            String sourcePath,
            Map<String, Object> schema,
            List<String> rootRequired,
            boolean required) {
        String[] segments = sourcePath.split("\\.");
        Map<String, Object> properties = rootProperties;
        List<String> requiredList = rootRequired;
        for (int i = 0; i < segments.length; i++) {
            String segment = segments[i];
            if (i == segments.length - 1) {
                properties.put(segment, schema);
                if (required && !requiredList.contains(segment)) {
                    requiredList.add(segment);
                }
                return;
            }
            Object existing = properties.get(segment);
            Map<String, Object> node;
            if (existing instanceof Map<?, ?> existingMap) {
                node = (Map<String, Object>) existingMap;
            } else {
                node = new LinkedHashMap<>();
                node.put("type", "object");
                node.put("properties", new LinkedHashMap<String, Object>());
                properties.put(segment, node);
            }
            Map<String, Object> childProperties = (Map<String, Object>) node.get("properties");
            List<String> childRequired = (List<String>) node.computeIfAbsent("required", k -> new ArrayList<String>());
            properties = childProperties;
            requiredList = childRequired;
        }
    }

    @SuppressWarnings("unchecked")
    private void putNestedValue(Map<String, Object> root, String sourcePath, Object value) {
        String[] segments = sourcePath.split("\\.");
        Map<String, Object> current = root;
        for (int i = 0; i < segments.length; i++) {
            String segment = segments[i];
            if (i == segments.length - 1) {
                current.put(segment, value);
                return;
            }
            Object existing = current.get(segment);
            if (existing instanceof Map<?, ?> existingMap) {
                current = (Map<String, Object>) existingMap;
            } else {
                Map<String, Object> child = new LinkedHashMap<>();
                current.put(segment, child);
                current = child;
            }
        }
    }

    @SuppressWarnings("unchecked")
    private void removeEmptyRequiredLists(Map<String, Object> properties) {
        for (Object value : properties.values()) {
            if (!(value instanceof Map<?, ?> rawNode)) {
                continue;
            }
            Map<String, Object> node = (Map<String, Object>) rawNode;
            Object nested = node.get("properties");
            if (nested instanceof Map<?, ?> nestedRaw) {
                Map<String, Object> nestedProperties = (Map<String, Object>) nestedRaw;
                removeEmptyRequiredLists(nestedProperties);
                Object required = node.get("required");
                if (required instanceof List<?> list && list.isEmpty()) {
                    node.remove("required");
                }
            }
        }
    }

    private String key(LeadIngestionTargetType type, String field) {
        return type.name() + ":" + field;
    }

    private String writePretty(Object value) {
        try {
            return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(value);
        } catch (Exception ex) {
            return "{}";
        }
    }

    private String writeCompact(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            return "{}";
        }
    }

    private String escapeSingleQuotes(String value) {
        return value.replace("'", "'\\''");
    }
}

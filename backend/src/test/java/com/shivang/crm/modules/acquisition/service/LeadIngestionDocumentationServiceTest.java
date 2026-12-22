package com.shivang.crm.modules.acquisition.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.shivang.crm.modules.acquisition.config.LeadIngestionConfig;
import com.shivang.crm.modules.acquisition.config.LeadIngestionTransportType;
import com.shivang.crm.modules.acquisition.dto.IntegrationDocumentationResponse;
import com.shivang.crm.modules.acquisition.dto.LeadIngestionTargetField;
import com.shivang.crm.modules.acquisition.mapping.LeadIngestionFieldMapping;
import com.shivang.crm.modules.acquisition.mapping.LeadIngestionTargetType;
import com.shivang.crm.modules.acquisition.mapping.LeadIngestionTransformType;
import com.shivang.crm.modules.acquisition.repository.LeadIngestionConfigRepository;
import com.shivang.crm.modules.acquisition.repository.LeadIngestionFieldMappingRepository;
import com.shivang.crm.shared.base.BaseEntity;
import com.shivang.crm.shared.exception.BusinessException;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class LeadIngestionDocumentationServiceTest {

    private LeadIngestionConfigRepository configRepository;
    private LeadIngestionFieldMappingRepository mappingRepository;
    private LeadIngestionTargetFieldService targetFieldService;
    private LeadIngestionMappingService mappingService;
    private LeadIngestionDocumentationService service;
    private ObjectMapper objectMapper;
    private UUID tenantId;
    private UUID configId;

    @BeforeEach
    void setUp() {
        configRepository = mock(LeadIngestionConfigRepository.class);
        mappingRepository = mock(LeadIngestionFieldMappingRepository.class);
        targetFieldService = mock(LeadIngestionTargetFieldService.class);
        mappingService = mock(LeadIngestionMappingService.class);
        objectMapper = new ObjectMapper();
        service = new LeadIngestionDocumentationService(
            configRepository,
            mappingRepository,
            targetFieldService,
            mappingService,
            objectMapper);
        tenantId = UUID.randomUUID();
        configId = UUID.randomUUID();

        when(mappingService.findActivationErrors(tenantId, configId)).thenReturn(List.of());
        when(targetFieldService.listTargetFields(tenantId)).thenReturn(List.of(
            LeadIngestionTargetField.builder()
                .targetType(LeadIngestionTargetType.STANDARD_FIELD)
                .fieldKey("firstName")
                .label("First name")
                .dataType("STRING")
                .required(true)
                .build(),
            LeadIngestionTargetField.builder()
                .targetType(LeadIngestionTargetType.STANDARD_FIELD)
                .fieldKey("email")
                .label("Email")
                .dataType("EMAIL")
                .required(false)
                .build(),
            LeadIngestionTargetField.builder()
                .targetType(LeadIngestionTargetType.CUSTOM_FIELD)
                .fieldKey("companySize")
                .label("Company size")
                .dataType("NUMBER")
                .required(false)
                .build()
        ));
        when(mappingRepository.findByTenantIdAndIngestionConfigIdAndDeletedFalseOrderByDisplayOrderAscCreatedAtAsc(tenantId, configId))
            .thenReturn(List.of(
                mapping("contact.firstName", LeadIngestionTargetType.STANDARD_FIELD, "firstName", true, LeadIngestionTransformType.TRIM, null),
                mapping("contact.email", LeadIngestionTargetType.STANDARD_FIELD, "email", false, LeadIngestionTransformType.LOWERCASE, null),
                mapping("meta.companySize", LeadIngestionTargetType.CUSTOM_FIELD, "companySize", false, LeadIngestionTransformType.NONE, null)
            ));

        stubConfig(LeadIngestionTransportType.API);
    }

    private void stubConfig(LeadIngestionTransportType type) {
        Map<String, Object> settings = new HashMap<>();
        settings.put("secret", "top-secret-value");
        LeadIngestionConfig config = LeadIngestionConfig.builder()
            .tenantId(tenantId)
            .name("Partner Direct API")
            .transportType(type)
            .publicKey("acq_test")
            .active(true)
            .settings(settings)
            .build();
        setId(config, configId);
        when(configRepository.findByIdAndTenantIdAndDeletedFalse(configId, tenantId))
            .thenReturn(Optional.of(config));
    }

    @Test
    void directApiDocumentationMatchesConfiguredMappings() throws Exception {
        IntegrationDocumentationResponse doc = service.getDocumentation(
            tenantId, configId, "https://crm.example.com/");

        assertThat(doc.getIntegrationName()).isEqualTo("Partner Direct API");
        assertThat(doc.getSourceType()).isEqualTo("API");
        assertThat(doc.getEndpointPath()).isEqualTo("/api/v1/public/direct/acq_test");
        assertThat(doc.getEndpointUrl()).isEqualTo("https://crm.example.com/api/v1/public/direct/acq_test");
        assertThat(doc.getMethod()).isEqualTo("POST");
        assertThat(doc.getContentType()).isEqualTo("application/json");
        assertThat(doc.getSuccessStatusCode()).isEqualTo(202);
        assertThat(doc.isActivationReady()).isTrue();

        assertThat(doc.getFields()).hasSize(3);
        assertThat(doc.getFields()).extracting("sourcePath")
            .containsExactly("contact.firstName", "contact.email", "meta.companySize");
        assertThat(doc.getFields().get(0).isRequiredInPayload()).isTrue();
        assertThat(doc.getFields().get(1).isRequiredInPayload()).isFalse();

        Map<String, Object> schema = doc.getRequestSchema();
        assertThat(schema.get("type")).isEqualTo("object");
        Map<String, Object> properties = asMap(schema.get("properties"));
        assertThat(properties).containsKeys("contact", "meta");
        assertThat(properties).doesNotContainKey("lastName");
        Map<String, Object> contact = asMap(properties.get("contact"));
        assertThat(asList(contact.get("required"))).contains("firstName");
        Map<String, Object> contactProps = asMap(contact.get("properties"));
        assertThat(contactProps).containsKeys("firstName", "email");
        assertThat(asMap(contactProps.get("email")).get("format")).isEqualTo("email");
        Map<String, Object> meta = asMap(properties.get("meta"));
        Map<String, Object> metaProps = asMap(meta.get("properties"));
        assertThat(asMap(metaProps.get("companySize")).get("type")).isEqualTo("number");

        JsonNode example = objectMapper.readTree(doc.getRequestExampleJson());
        assertThat(example.get("contact").get("firstName").asText()).isEqualTo("John");
        assertThat(example.get("contact").get("email").asText()).isEqualTo("john.doe@example.com");
        assertThat(example.get("contact").has("lastName")).isFalse();
        assertThat(example.get("meta").get("companySize").isNumber()).isTrue();

        assertThat(doc.getCurlExample())
            .contains("curl -X POST 'https://crm.example.com/api/v1/public/direct/acq_test'")
            .contains("-H 'Content-Type: application/json'")
            .contains("\"contact\":{\"firstName\":\"John\"");
        assertThat(doc.getRequiredHeaderLines()).containsExactly("Content-Type: application/json");

        assertThat(doc.getSuccessResponseExample()).containsEntry("success", true);
        Map<String, Object> data = asMap(doc.getSuccessResponseExample().get("data"));
        assertThat(data).containsEntry("status", "PROCESSED");
        assertThat(doc.getErrorResponses()).isNotEmpty();
        assertThat(doc.getValidationErrorExample()).containsEntry("success", false);

        String serialized = objectMapper.writeValueAsString(doc);
        assertThat(serialized).doesNotContain("top-secret-value");
    }

    @Test
    void webhookDocumentationUsesWebhookEndpointAndStatesSignatureStatus() {
        stubConfig(LeadIngestionTransportType.WEBHOOK);

        IntegrationDocumentationResponse doc = service.getDocumentation(
            tenantId, configId, "https://crm.example.com");

        assertThat(doc.getSourceType()).isEqualTo("WEBHOOK");
        assertThat(doc.getEndpointPath()).isEqualTo("/api/v1/public/acquisition/acq_test");
        assertThat(doc.getAuthentication()).contains("No HMAC or signature verification");
        assertThat(doc.getCurlExample()).contains("/api/v1/public/acquisition/acq_test");
    }

    @Test
    void documentationRejectsUnsupportedLegacyTransport() {
        stubConfig(LeadIngestionTransportType.FORM);

        assertThatThrownBy(() -> service.getDocumentation(tenantId, configId, "https://crm.example.com"))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("only available for Direct API and Webhook");
    }

    @Test
    void requiredMappingWithDefaultValueIsNotRequiredInPayload() {
        when(mappingRepository.findByTenantIdAndIngestionConfigIdAndDeletedFalseOrderByDisplayOrderAscCreatedAtAsc(tenantId, configId))
            .thenReturn(List.of(
                mapping("contact.firstName", LeadIngestionTargetType.STANDARD_FIELD, "firstName", true, LeadIngestionTransformType.TRIM, "Unknown")
            ));

        IntegrationDocumentationResponse doc = service.getDocumentation(tenantId, configId, "https://crm.example.com");

        assertThat(doc.getFields().get(0).isRequiredInPayload()).isFalse();
        Map<String, Object> contact = asMap(asMap(doc.getRequestSchema().get("properties")).get("contact"));
        assertThat(contact.get("required")).isNull();
    }

    @Test
    void tenantIsolationHidesAnotherTenantsSource() {
        UUID otherTenant = UUID.randomUUID();
        assertThatThrownBy(() -> service.getDocumentation(otherTenant, configId, "https://crm.example.com"))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("not found");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> asMap(Object value) {
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private List<String> asList(Object value) {
        return (List<String>) value;
    }

    private LeadIngestionFieldMapping mapping(
            String sourcePath,
            LeadIngestionTargetType targetType,
            String targetField,
            boolean required,
            LeadIngestionTransformType transform,
            String defaultValue) {
        return LeadIngestionFieldMapping.builder()
            .tenantId(tenantId)
            .ingestionConfigId(configId)
            .sourcePath(sourcePath)
            .targetType(targetType)
            .targetField(targetField)
            .transformType(transform)
            .defaultValue(defaultValue)
            .required(required)
            .active(true)
            .displayOrder(0)
            .build();
    }

    private void setId(BaseEntity entity, UUID id) {
        try {
            var field = BaseEntity.class.getDeclaredField("id");
            field.setAccessible(true);
            field.set(entity, id);
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        }
    }
}

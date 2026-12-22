package com.shivang.crm.modules.acquisition.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.shivang.crm.modules.acquisition.config.LeadIngestionConfig;
import com.shivang.crm.modules.acquisition.config.LeadIngestionTransportType;
import com.shivang.crm.modules.acquisition.dto.LeadIngestionFieldMappingRequest;
import com.shivang.crm.modules.acquisition.dto.LeadIngestionTargetField;
import com.shivang.crm.modules.acquisition.mapping.LeadIngestionFieldMapping;
import com.shivang.crm.modules.acquisition.mapping.LeadIngestionTargetType;
import com.shivang.crm.modules.acquisition.mapping.LeadIngestionTransformType;
import com.shivang.crm.modules.acquisition.repository.LeadIngestionConfigRepository;
import com.shivang.crm.modules.acquisition.repository.LeadIngestionEventRepository;
import com.shivang.crm.modules.acquisition.repository.LeadIngestionFieldMappingRepository;
import com.shivang.crm.modules.integration.webhook.JsonPathValueExtractor;
import com.shivang.crm.shared.exception.BusinessException;
import com.shivang.crm.shared.base.BaseEntity;

import tools.jackson.databind.ObjectMapper;

class LeadIngestionMappingValidationTest {

    private LeadIngestionConfigRepository configRepository;
    private LeadIngestionFieldMappingRepository mappingRepository;
    private LeadIngestionTargetFieldService targetFieldService;
    private LeadIngestionMappingService service;
    private UUID tenantId;
    private UUID configId;

    private LeadIngestionTargetField firstNameTarget;
    private LeadIngestionTargetField emailTarget;
    private LeadIngestionTargetField scoreTarget;

    @BeforeEach
    void setUp() {
        configRepository = mock(LeadIngestionConfigRepository.class);
        mappingRepository = mock(LeadIngestionFieldMappingRepository.class);
        targetFieldService = mock(LeadIngestionTargetFieldService.class);
        service = new LeadIngestionMappingService(
            configRepository,
            mappingRepository,
            mock(LeadIngestionEventRepository.class),
            targetFieldService,
            new JsonPathValueExtractor(),
            new ObjectMapper());
        tenantId = UUID.randomUUID();
        configId = UUID.randomUUID();

        LeadIngestionConfig config = LeadIngestionConfig.builder()
            .tenantId(tenantId)
            .name("Direct API")
            .transportType(LeadIngestionTransportType.API)
            .active(false)
            .build();
        setId(config, configId);
        when(configRepository.findByIdAndTenantIdAndDeletedFalse(configId, tenantId))
            .thenReturn(Optional.of(config));

        firstNameTarget = LeadIngestionTargetField.builder()
            .targetType(LeadIngestionTargetType.STANDARD_FIELD)
            .fieldKey("firstName")
            .label("firstName")
            .dataType("STRING")
            .required(true)
            .build();
        emailTarget = LeadIngestionTargetField.builder()
            .targetType(LeadIngestionTargetType.STANDARD_FIELD)
            .fieldKey("email")
            .label("email")
            .dataType("STRING")
            .required(false)
            .build();
        scoreTarget = LeadIngestionTargetField.builder()
            .targetType(LeadIngestionTargetType.STANDARD_FIELD)
            .fieldKey("score")
            .label("score")
            .dataType("INTEGER")
            .required(false)
            .build();

        when(targetFieldService.listTargetFields(tenantId))
            .thenReturn(List.of(firstNameTarget, emailTarget, scoreTarget));
        when(targetFieldService.findTargetField(tenantId, LeadIngestionTargetType.STANDARD_FIELD, "firstName"))
            .thenReturn(firstNameTarget);
        when(targetFieldService.findTargetField(tenantId, LeadIngestionTargetType.STANDARD_FIELD, "email"))
            .thenReturn(emailTarget);
        when(targetFieldService.findTargetField(tenantId, LeadIngestionTargetType.STANDARD_FIELD, "score"))
            .thenReturn(scoreTarget);
        when(targetFieldService.findTargetField(tenantId, LeadIngestionTargetType.STANDARD_FIELD, "lastName"))
            .thenReturn(null);
    }

    @Test
    void activationFailsWhenRequiredFirstNameIsMissing() {
        LeadIngestionFieldMapping email = mapping("email", "STANDARD_FIELD", "email", true, null, null);
        when(mappingRepository.findByTenantIdAndIngestionConfigIdAndDeletedFalseOrderByDisplayOrderAscCreatedAtAsc(tenantId, configId))
            .thenReturn(List.of(email));

        List<String> errors = service.findActivationErrors(tenantId, configId);

        assertThat(errors).anyMatch(error -> error.contains("Missing required mapping") && error.contains("firstName"));
        assertThatThrownBy(() -> service.requireActivationReady(tenantId, configId))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("firstName");
    }

    @Test
    void activationPassesWhenRequiredFirstNameIsMapped() {
        LeadIngestionFieldMapping firstName = mapping("firstName", "STANDARD_FIELD", "firstName", true, null, null);
        when(mappingRepository.findByTenantIdAndIngestionConfigIdAndDeletedFalseOrderByDisplayOrderAscCreatedAtAsc(tenantId, configId))
            .thenReturn(List.of(firstName));

        assertThat(service.findActivationErrors(tenantId, configId)).isEmpty();
        service.requireActivationReady(tenantId, configId);
    }

    @Test
    void activationRejectsDuplicateActiveTargets() {
        LeadIngestionFieldMapping first = mapping("firstName", "STANDARD_FIELD", "firstName", true, null, null);
        LeadIngestionFieldMapping duplicate = mapping("otherName", "STANDARD_FIELD", "firstName", true, null, null);
        when(mappingRepository.findByTenantIdAndIngestionConfigIdAndDeletedFalseOrderByDisplayOrderAscCreatedAtAsc(tenantId, configId))
            .thenReturn(List.of(first, duplicate));

        List<String> errors = service.findActivationErrors(tenantId, configId);

        assertThat(errors).anyMatch(error -> error.contains("Duplicate mapping target"));
    }

    @Test
    void activationRejectsInvalidDefaultValueDataType() {
        LeadIngestionFieldMapping firstName = mapping("firstName", "STANDARD_FIELD", "firstName", true, null, null);
        LeadIngestionFieldMapping score = mapping("meta.score", "STANDARD_FIELD", "score", true, null, "not-a-number");
        when(mappingRepository.findByTenantIdAndIngestionConfigIdAndDeletedFalseOrderByDisplayOrderAscCreatedAtAsc(tenantId, configId))
            .thenReturn(List.of(firstName, score));

        List<String> errors = service.findActivationErrors(tenantId, configId);

        assertThat(errors).anyMatch(error -> error.contains("score") && error.contains("must be a number"));
    }

    @Test
    void createMappingRejectsDuplicateActiveTarget() {
        when(targetFieldService.isSupportedTarget(LeadIngestionTargetType.STANDARD_FIELD, "email", tenantId))
            .thenReturn(true);
        LeadIngestionFieldMapping existing = mapping("email", "STANDARD_FIELD", "email", true, null, null);
        when(mappingRepository.findByTenantIdAndIngestionConfigIdAndTargetTypeAndTargetFieldAndDeletedFalse(
            tenantId, configId, LeadIngestionTargetType.STANDARD_FIELD, "email"))
            .thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.createMapping(tenantId, configId,
            LeadIngestionFieldMappingRequest.builder()
                .sourcePath("contact.email")
                .targetType(LeadIngestionTargetType.STANDARD_FIELD)
                .targetField("email")
                .transformType(LeadIngestionTransformType.NONE)
                .build()))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("Duplicate mapping target");
    }

    @Test
    void createMappingRejectsInvalidDefaultValueType() {
        when(targetFieldService.isSupportedTarget(LeadIngestionTargetType.STANDARD_FIELD, "score", tenantId))
            .thenReturn(true);

        assertThatThrownBy(() -> service.createMapping(tenantId, configId,
            LeadIngestionFieldMappingRequest.builder()
                .sourcePath("meta.score")
                .targetType(LeadIngestionTargetType.STANDARD_FIELD)
                .targetField("score")
                .defaultValue("high")
                .transformType(LeadIngestionTransformType.NONE)
                .build()))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("must be a number");
    }

    @Test
    void createMappingRejectsUnsupportedTransformChain() {
        when(targetFieldService.isSupportedTarget(LeadIngestionTargetType.STANDARD_FIELD, "email", tenantId))
            .thenReturn(true);

        assertThatThrownBy(() -> service.createMapping(tenantId, configId,
            LeadIngestionFieldMappingRequest.builder()
                .sourcePath("contact.email")
                .targetType(LeadIngestionTargetType.STANDARD_FIELD)
                .targetField("email")
                .transformType(LeadIngestionTransformType.TRIM)
                .transformConfig(java.util.Map.of("chain", List.of("TRIM", "EXPLODE")))
                .build()))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("Invalid transform in chain");
    }

    @Test
    void tenantCannotAccessAnotherTenantsConfig() {
        UUID otherTenant = UUID.randomUUID();
        assertThatThrownBy(() -> service.assertConfigOwnership(otherTenant, configId))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("not found");
    }

    @Test
    void mappingTargetIsScopedToTenantTargetField() {
        when(targetFieldService.isSupportedTarget(eq(LeadIngestionTargetType.STANDARD_FIELD), eq("lastName"), eq(tenantId)))
            .thenReturn(false);

        assertThatThrownBy(() -> service.createMapping(tenantId, configId,
            LeadIngestionFieldMappingRequest.builder()
                .sourcePath("lastName")
                .targetType(LeadIngestionTargetType.STANDARD_FIELD)
                .targetField("lastName")
                .build()))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("Unsupported target field");
    }

    private LeadIngestionFieldMapping mapping(
            String sourcePath,
            String targetType,
            String targetField,
            boolean active,
            LeadIngestionTransformType transformType,
            String defaultValue) {
        return LeadIngestionFieldMapping.builder()
            .tenantId(tenantId)
            .ingestionConfigId(configId)
            .sourcePath(sourcePath)
            .targetType(LeadIngestionTargetType.valueOf(targetType))
            .targetField(targetField)
            .transformType(transformType == null ? LeadIngestionTransformType.NONE : transformType)
            .defaultValue(defaultValue)
            .required(true)
            .active(active)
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

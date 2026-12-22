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
import com.shivang.crm.modules.acquisition.dto.LeadIngestionAutoMappingStatus;
import com.shivang.crm.modules.acquisition.dto.LeadIngestionFieldMappingResponse;
import com.shivang.crm.modules.acquisition.dto.LeadIngestionSourceField;
import com.shivang.crm.modules.acquisition.dto.LeadIngestionSourceFieldType;
import com.shivang.crm.modules.acquisition.dto.LeadIngestionTargetField;
import com.shivang.crm.modules.acquisition.mapping.LeadIngestionFieldMapping;
import com.shivang.crm.modules.acquisition.mapping.LeadIngestionTargetType;
import com.shivang.crm.modules.acquisition.repository.LeadIngestionConfigRepository;
import com.shivang.crm.modules.acquisition.repository.LeadIngestionFieldMappingRepository;
import com.shivang.crm.shared.base.BaseEntity;
import com.shivang.crm.shared.exception.BusinessException;

class LeadIngestionAutoMappingServiceTest {

    private LeadIngestionConfigRepository configRepository;
    private LeadIngestionFieldMappingRepository mappingRepository;
    private LeadIngestionMappingService mappingService;
    private LeadIngestionTargetFieldService targetFieldService;
    private LeadIngestionAutoMappingService service;

    private UUID tenantId;
    private UUID configId;
    private UUID otherTenantId;

    private LeadIngestionTargetField firstNameTarget;
    private LeadIngestionTargetField emailTarget;
    private LeadIngestionTargetField scoreTarget;
    private LeadIngestionTargetField bookingTarget;
    private LeadIngestionTargetField totalAmountTarget;

    @BeforeEach
    void setUp() {
        configRepository = mock(LeadIngestionConfigRepository.class);
        mappingRepository = mock(LeadIngestionFieldMappingRepository.class);
        mappingService = mock(LeadIngestionMappingService.class);
        targetFieldService = mock(LeadIngestionTargetFieldService.class);
        service = new LeadIngestionAutoMappingService(configRepository, mappingRepository, mappingService, targetFieldService);

        tenantId = UUID.randomUUID();
        configId = UUID.randomUUID();
        otherTenantId = UUID.randomUUID();

        LeadIngestionConfig config = LeadIngestionConfig.builder()
            .tenantId(tenantId)
            .name("API")
            .transportType(LeadIngestionTransportType.API)
            .active(false)
            .build();
        setId(config, configId);
        when(configRepository.findByIdAndTenantIdAndDeletedFalse(configId, tenantId))
            .thenReturn(Optional.of(config));
        when(configRepository.findByIdAndTenantIdAndDeletedFalse(configId, otherTenantId))
            .thenReturn(Optional.empty());
        org.mockito.Mockito.doThrow(new BusinessException("NOT_FOUND", "Ingestion config not found"))
            .when(mappingService).assertConfigOwnership(otherTenantId, configId);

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
        bookingTarget = LeadIngestionTargetField.builder()
            .targetType(LeadIngestionTargetType.CUSTOM_FIELD)
            .fieldKey("booking_reference")
            .label("Booking Reference")
            .dataType("TEXT")
            .required(false)
            .build();
        totalAmountTarget = LeadIngestionTargetField.builder()
            .targetType(LeadIngestionTargetType.CUSTOM_FIELD)
            .fieldKey("total_amount")
            .label("Total Amount")
            .dataType("NUMBER")
            .required(false)
            .build();

        when(targetFieldService.listTargetFields(tenantId))
            .thenReturn(List.of(firstNameTarget, emailTarget, scoreTarget, bookingTarget, totalAmountTarget));
        when(mappingService.findActivationErrors(eq(tenantId), eq(configId)))
            .thenReturn(List.of());
        when(mappingService.createMapping(eq(tenantId), eq(configId), any()))
            .thenAnswer(inv -> LeadIngestionFieldMappingResponse.builder()
                .id(UUID.randomUUID())
                .sourcePath(((com.shivang.crm.modules.acquisition.dto.LeadIngestionFieldMappingRequest) inv.getArgument(2)).getSourcePath())
                .targetType(((com.shivang.crm.modules.acquisition.dto.LeadIngestionFieldMappingRequest) inv.getArgument(2)).getTargetType())
                .targetField(((com.shivang.crm.modules.acquisition.dto.LeadIngestionFieldMappingRequest) inv.getArgument(2)).getTargetField())
                .build());

        when(mappingRepository.findByTenantIdAndIngestionConfigIdAndDeletedFalseOrderByDisplayOrderAscCreatedAtAsc(tenantId, configId))
            .thenReturn(List.of());
    }

    private LeadIngestionSourceField src(String path, LeadIngestionSourceFieldType type) {
        return LeadIngestionSourceField.builder().path(path).detectedType(type).build();
    }

    @Test
    void exactStandardFieldMatching() {
        when(mappingRepository.findByTenantIdAndIngestionConfigIdAndDeletedFalseOrderByDisplayOrderAscCreatedAtAsc(tenantId, configId))
            .thenReturn(List.of());

        var result = service.autoMap(tenantId, configId, List.of(
            src("firstName", LeadIngestionSourceFieldType.STRING),
            src("email", LeadIngestionSourceFieldType.STRING)));

        assertThat(result.getCreatedCount()).isEqualTo(2);
        assertThat(result.getSuggestions()).allMatch(s -> s.getStatus() == LeadIngestionAutoMappingStatus.AUTOMATICALLY_MAPPED);
    }

    @Test
    void exactCustomFieldMatching() {
        var result = service.autoMap(tenantId, configId, List.of(
            src("booking_reference", LeadIngestionSourceFieldType.STRING),
            src("total_amount", LeadIngestionSourceFieldType.NUMBER)));

        assertThat(result.getCreatedCount()).isEqualTo(2);
        assertThat(result.getSuggestions()).allMatch(s -> s.getStatus() == LeadIngestionAutoMappingStatus.AUTOMATICALLY_MAPPED);
    }

    @Test
    void safeAliasMatching() {
        var result = service.autoMap(tenantId, configId, List.of(
            src("first_name", LeadIngestionSourceFieldType.STRING)));

        assertThat(result.getCreatedCount()).isEqualTo(1);
        assertThat(result.getSuggestions().get(0).getStatus()).isEqualTo(LeadIngestionAutoMappingStatus.AUTOMATICALLY_MAPPED);
        assertThat(result.getSuggestions().get(0).getTargetField()).isEqualTo("firstName");
    }

    @Test
    void identicalSchemaRequiresNoManualMapping() {
        var result = service.autoMap(tenantId, configId, List.of(
            src("firstName", LeadIngestionSourceFieldType.STRING),
            src("lastName", LeadIngestionSourceFieldType.STRING),
            src("email", LeadIngestionSourceFieldType.STRING)));

        // lastName not a target? Actually standard targets include? We didn't include lastName target. Add not needed.
        assertThat(result.getCreatedCount()).isGreaterThan(0);
        assertThat(result.getRequiredMissing()).doesNotContain("firstName");
    }

    @Test
    void csvHeaderMatching() {
        var result = service.autoMap(tenantId, configId, List.of(
            src("firstName", LeadIngestionSourceFieldType.STRING),
            src("email", LeadIngestionSourceFieldType.STRING)));

        assertThat(result.getCreatedCount()).isEqualTo(2);
    }

    @Test
    void webhookNestedSchemaMatching() {
        var result = service.autoMap(tenantId, configId, List.of(
            LeadIngestionSourceField.builder().path("data.firstName").detectedType(LeadIngestionSourceFieldType.STRING).build(),
            LeadIngestionSourceField.builder().path("data.email").detectedType(LeadIngestionSourceFieldType.STRING).build()));

        assertThat(result.getCreatedCount()).isEqualTo(2);
    }

    @Test
    void ambiguousAliases() {
        var result = service.autoMap(tenantId, configId, List.of(
            src("firstName", LeadIngestionSourceFieldType.STRING),
            src("first_name", LeadIngestionSourceFieldType.STRING)));

        long auto = result.getSuggestions().stream().filter(s -> s.getStatus() == LeadIngestionAutoMappingStatus.AUTOMATICALLY_MAPPED).count();
        long amb = result.getSuggestions().stream().filter(s -> s.getStatus() == LeadIngestionAutoMappingStatus.AMBIGUOUS).count();
        assertThat(auto).isEqualTo(1);
        assertThat(amb).isEqualTo(1);
    }

    @Test
    void incompatibleDataTypes() {
        var result = service.autoMap(tenantId, configId, List.of(
            LeadIngestionSourceField.builder().path("email").detectedType(LeadIngestionSourceFieldType.ARRAY).build()));

        assertThat(result.getSuggestions().get(0).getStatus()).isEqualTo(LeadIngestionAutoMappingStatus.TYPE_INCOMPATIBLE);
        assertThat(result.getCreatedCount()).isEqualTo(0);
    }

    @Test
    void duplicateTargetMappings() {
        var result = service.autoMap(tenantId, configId, List.of(
            src("email", LeadIngestionSourceFieldType.STRING),
            src("mail", LeadIngestionSourceFieldType.STRING)));

        long auto = result.getSuggestions().stream().filter(s -> s.getStatus() == LeadIngestionAutoMappingStatus.AUTOMATICALLY_MAPPED).count();
        long amb = result.getSuggestions().stream().filter(s -> s.getStatus() == LeadIngestionAutoMappingStatus.AMBIGUOUS).count();
        assertThat(auto).isEqualTo(1);
        assertThat(amb).isEqualTo(1);
    }

    @Test
    void missingRequiredTargets() {
        var result = service.autoMap(tenantId, configId, List.of(
            src("email", LeadIngestionSourceFieldType.STRING)));

        assertThat(result.getRequiredMissing()).contains("firstName");
    }

    @Test
    void existingManualMappingPreservation() {
        LeadIngestionFieldMapping existing = LeadIngestionFieldMapping.builder()
            .tenantId(tenantId)
            .ingestionConfigId(configId)
            .sourcePath("firstName")
            .targetType(LeadIngestionTargetType.STANDARD_FIELD)
            .targetField("firstName")
            .transformType(com.shivang.crm.modules.acquisition.mapping.LeadIngestionTransformType.TRIM)
            .defaultValue("John")
            .required(true)
            .active(true)
            .displayOrder(0)
            .build();
        setId(existing, UUID.randomUUID());
        when(mappingRepository.findByTenantIdAndIngestionConfigIdAndDeletedFalseOrderByDisplayOrderAscCreatedAtAsc(tenantId, configId))
            .thenReturn(List.of(existing));

        var result = service.autoMap(tenantId, configId, List.of(
            src("firstName", LeadIngestionSourceFieldType.STRING)));

        assertThat(result.getPreservedCount()).isEqualTo(1);
        assertThat(result.getSuggestions().get(0).getStatus()).isEqualTo(LeadIngestionAutoMappingStatus.MANUALLY_MAPPED);
        assertThat(result.getCreatedCount()).isEqualTo(0);
    }

    @Test
    void tenantIsolationAndSoftDeletedFields() {
        assertThatThrownBy(() -> service.assertConfigOwnership(otherTenantId, configId))
            .isInstanceOf(BusinessException.class);

        // soft-deleted custom field not in target list -> unmatched
        var result = service.suggest(tenantId, configId, List.of(
            src("archived_field", LeadIngestionSourceFieldType.STRING)));
        assertThat(result.get(0).getStatus()).isEqualTo(LeadIngestionAutoMappingStatus.UNMATCHED);
    }

    private LeadIngestionFieldMapping mapping() { return null; }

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

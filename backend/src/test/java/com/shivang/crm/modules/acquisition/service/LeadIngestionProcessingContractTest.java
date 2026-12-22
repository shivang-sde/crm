package com.shivang.crm.modules.acquisition.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.shivang.crm.modules.acquisition.config.LeadIngestionConfig;
import com.shivang.crm.modules.acquisition.config.LeadIngestionTransportType;
import com.shivang.crm.modules.acquisition.event.LeadIngestionEvent;
import com.shivang.crm.modules.acquisition.event.LeadIngestionEventStatus;
import com.shivang.crm.modules.acquisition.event.LeadIngestionFailureStage;
import com.shivang.crm.modules.acquisition.mapping.LeadIngestionFieldMapping;
import com.shivang.crm.modules.acquisition.mapping.LeadIngestionTargetType;
import com.shivang.crm.modules.acquisition.mapping.LeadIngestionTransformType;
import com.shivang.crm.modules.acquisition.repository.LeadIngestionConfigRepository;
import com.shivang.crm.modules.acquisition.repository.LeadIngestionEventRepository;
import com.shivang.crm.modules.acquisition.repository.LeadIngestionFieldMappingRepository;
import com.shivang.crm.modules.integration.webhook.JsonPathValueExtractor;
import com.shivang.crm.modules.lead.dto.LeadCreateRequest;
import com.shivang.crm.modules.lead.dto.LeadResponse;
import com.shivang.crm.modules.lead.entity.LeadStatus;
import com.shivang.crm.modules.lead.repository.LeadCustomFieldRepository;
import com.shivang.crm.modules.lead.repository.LeadRepository;
import com.shivang.crm.modules.lead.repository.LeadSourceRepository;
import com.shivang.crm.modules.lead.repository.LeadStatusRepository;
import com.shivang.crm.modules.lead.service.LeadService;
import com.shivang.crm.shared.base.BaseEntity;
import com.shivang.crm.shared.exception.BusinessException;

import tools.jackson.databind.ObjectMapper;

class LeadIngestionProcessingContractTest {

    private LeadIngestionEventRepository eventRepository;
    private LeadIngestionConfigRepository configRepository;
    private LeadIngestionFieldMappingRepository mappingRepository;
    private LeadIngestionTargetFieldService targetFieldService;
    private LeadIngestionMappingService mappingService;
    private LeadIngestionValidationService validationService;
    private LeadIngestionSystemActorService systemActorService;
    private LeadService leadService;
    private LeadRepository leadRepository;
    private LeadIngestionProcessingService processingService;

    private UUID tenantId;
    private UUID configId;
    private UUID eventId;
    private UUID defaultStatusId;
    private UUID systemActorId;
    private UUID leadId;

    @BeforeEach
    void setUp() {
        eventRepository = mock(LeadIngestionEventRepository.class);
        configRepository = mock(LeadIngestionConfigRepository.class);
        mappingRepository = mock(LeadIngestionFieldMappingRepository.class);
        targetFieldService = mock(LeadIngestionTargetFieldService.class);
        LeadCustomFieldRepository customFieldRepository = mock(LeadCustomFieldRepository.class);
        LeadSourceRepository sourceRepository = mock(LeadSourceRepository.class);
        LeadStatusRepository statusRepository = mock(LeadStatusRepository.class);
        systemActorService = mock(LeadIngestionSystemActorService.class);
        leadService = mock(LeadService.class);
        leadRepository = mock(LeadRepository.class);

        ObjectMapper objectMapper = new ObjectMapper();
        mappingService = new LeadIngestionMappingService(
            configRepository,
            mappingRepository,
            eventRepository,
            targetFieldService,
            new JsonPathValueExtractor(),
            objectMapper);
        validationService = new LeadIngestionValidationService(
            customFieldRepository,
            sourceRepository,
            statusRepository);
        processingService = new LeadIngestionProcessingService(
            eventRepository,
            configRepository,
            mappingService,
            validationService,
            systemActorService,
            leadService,
            leadRepository);

        tenantId = UUID.randomUUID();
        configId = UUID.randomUUID();
        eventId = UUID.randomUUID();
        defaultStatusId = UUID.randomUUID();
        systemActorId = UUID.randomUUID();
        leadId = UUID.randomUUID();

        LeadIngestionConfig config = LeadIngestionConfig.builder()
            .tenantId(tenantId)
            .name("Direct API")
            .transportType(LeadIngestionTransportType.API)
            .publicKey("acq_direct")
            .active(true)
            .build();
        setId(config, configId);
        when(configRepository.findByIdAndTenantIdAndDeletedFalse(configId, tenantId))
            .thenReturn(Optional.of(config));
        when(targetFieldService.listTargetFields(tenantId)).thenReturn(List.of());

        LeadStatus status = mock(LeadStatus.class);
        when(status.getId()).thenReturn(defaultStatusId);
        when(statusRepository.findDefaultStatusByTenant(tenantId)).thenReturn(Optional.of(status));
        when(customFieldRepository.findActiveFieldsByTenant(tenantId)).thenReturn(List.of());
        when(customFieldRepository.findByTenantIdOrderByDisplayOrder(tenantId)).thenReturn(List.of());

        when(systemActorService.ensureSystemActor(tenantId)).thenReturn(systemActorId);
        when(leadService.createLeadInternal(eq(tenantId), eq(systemActorId), any(LeadCreateRequest.class), anyMap()))
            .thenReturn(LeadResponse.builder().id(leadId).build());
    }

    private LeadIngestionEvent stubEvent(Map<String, Object> payload, UUID eventTenantId) {
        LeadIngestionEvent event = LeadIngestionEvent.builder()
            .tenantId(eventTenantId)
            .ingestionConfigId(configId)
            .rawPayload(payload)
            .headers(Map.of())
            .status(LeadIngestionEventStatus.RECEIVED)
            .receivedAt(Instant.now())
            .build();
        setId(event, eventId);
        when(eventRepository.findByIdForUpdate(eventId)).thenReturn(Optional.of(event));
        when(eventRepository.findByIdAndTenantIdAndIngestionConfigIdAndDeletedFalse(eventId, tenantId, configId))
            .thenReturn(Optional.of(event));
        when(eventRepository.save(any(LeadIngestionEvent.class))).thenAnswer(inv -> inv.getArgument(0));
        return event;
    }

    private LeadIngestionFieldMapping mapping(String sourcePath, String targetField, boolean required) {
        return LeadIngestionFieldMapping.builder()
            .tenantId(tenantId)
            .ingestionConfigId(configId)
            .sourcePath(sourcePath)
            .targetType(LeadIngestionTargetType.STANDARD_FIELD)
            .targetField(targetField)
            .transformType(LeadIngestionTransformType.NONE)
            .required(required)
            .active(true)
            .displayOrder(0)
            .build();
    }

    @Test
    void validDirectPayloadCreatesExpectedLead() {
        stubEvent(Map.of("firstName", "Jane", "email", "jane@example.com"), tenantId);
        when(mappingRepository.findByTenantIdAndIngestionConfigIdAndDeletedFalseOrderByDisplayOrderAscCreatedAtAsc(tenantId, configId))
            .thenReturn(List.of(
                mapping("firstName", "firstName", true),
                mapping("email", "email", false)
            ));

        LeadIngestionEvent result = processingService.processEvent(tenantId, configId, eventId);

        assertThat(result.getStatus()).isEqualTo(LeadIngestionEventStatus.PROCESSED);
        assertThat(result.getLeadId()).isEqualTo(leadId);
        assertThat(result.getFailureStage()).isNull();

        ArgumentCaptor<LeadCreateRequest> captor = ArgumentCaptor.forClass(LeadCreateRequest.class);
        verify(leadService).createLeadInternal(eq(tenantId), eq(systemActorId), captor.capture(), anyMap());
        LeadCreateRequest request = captor.getValue();
        assertThat(request.getFirstName()).isEqualTo("Jane");
        assertThat(request.getEmail()).isEqualTo("jane@example.com");
        assertThat(request.getStatusId()).isEqualTo(defaultStatusId);
    }

    @Test
    void missingRequiredMappedFieldIsRejectedBeforeLeadCreation() {
        stubEvent(Map.of("firstName", "Jane"), tenantId);
        when(mappingRepository.findByTenantIdAndIngestionConfigIdAndDeletedFalseOrderByDisplayOrderAscCreatedAtAsc(tenantId, configId))
            .thenReturn(List.of(
                mapping("firstName", "firstName", true),
                mapping("email", "email", true)
            ));

        LeadIngestionEvent result = processingService.processEvent(tenantId, configId, eventId);

        assertThat(result.getStatus()).isEqualTo(LeadIngestionEventStatus.REJECTED);
        assertThat(result.getFailureStage()).isEqualTo(LeadIngestionFailureStage.MAPPING);
        assertThat(result.getErrorCode()).isEqualTo("MAPPING_ERROR");
        assertThat(result.getErrorMessage()).contains("email");
        verify(leadService, never()).createLeadInternal(any(), any(), any(), anyMap());
    }

    @Test
    void missingMandatoryFirstNameIsRejectedByValidation() {
        stubEvent(Map.of("email", "jane@example.com"), tenantId);
        when(mappingRepository.findByTenantIdAndIngestionConfigIdAndDeletedFalseOrderByDisplayOrderAscCreatedAtAsc(tenantId, configId))
            .thenReturn(List.of(mapping("email", "email", false)));

        LeadIngestionEvent result = processingService.processEvent(tenantId, configId, eventId);

        assertThat(result.getStatus()).isEqualTo(LeadIngestionEventStatus.REJECTED);
        assertThat(result.getFailureStage()).isEqualTo(LeadIngestionFailureStage.VALIDATION);
        assertThat(result.getErrorCode()).isEqualTo("VALIDATION_ERROR");
        assertThat(result.getErrorMessage()).contains("firstName");
        verify(leadService, never()).createLeadInternal(any(), any(), any(), anyMap());
    }

    @Test
    void invalidScoreDataTypeIsRejected() {
        stubEvent(Map.of("firstName", "Jane", "score", "high"), tenantId);
        when(mappingRepository.findByTenantIdAndIngestionConfigIdAndDeletedFalseOrderByDisplayOrderAscCreatedAtAsc(tenantId, configId))
            .thenReturn(List.of(
                mapping("firstName", "firstName", true),
                mapping("score", "score", false)
            ));

        LeadIngestionEvent result = processingService.processEvent(tenantId, configId, eventId);

        assertThat(result.getStatus()).isEqualTo(LeadIngestionEventStatus.REJECTED);
        assertThat(result.getFailureStage()).isEqualTo(LeadIngestionFailureStage.VALIDATION);
        assertThat(result.getErrorMessage()).contains("INVALID_SCORE");
        verify(leadService, never()).createLeadInternal(any(), any(), any(), anyMap());
    }

    @Test
    void invalidEmailFormatIsRejected() {
        stubEvent(Map.of("firstName", "Jane", "email", "not-an-email"), tenantId);
        when(mappingRepository.findByTenantIdAndIngestionConfigIdAndDeletedFalseOrderByDisplayOrderAscCreatedAtAsc(tenantId, configId))
            .thenReturn(List.of(
                mapping("firstName", "firstName", true),
                mapping("email", "email", false)
            ));

        LeadIngestionEvent result = processingService.processEvent(tenantId, configId, eventId);

        assertThat(result.getStatus()).isEqualTo(LeadIngestionEventStatus.REJECTED);
        assertThat(result.getFailureStage()).isEqualTo(LeadIngestionFailureStage.VALIDATION);
        assertThat(result.getErrorMessage()).contains("INVALID_EMAIL");
        verify(leadService, never()).createLeadInternal(any(), any(), any(), anyMap());
    }

    @Test
    void eventFromAnotherTenantCannotBeProcessed() {
        UUID otherTenant = UUID.randomUUID();
        stubEvent(Map.of("firstName", "Jane"), otherTenant);

        assertThatThrownBy(() -> processingService.processEvent(tenantId, configId, eventId))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("does not belong");
        verify(leadService, never()).createLeadInternal(any(), any(), any(), anyMap());
    }

    @Test
    void anotherTenantCannotLoadConfigForMappingPreview() {
        UUID otherTenant = UUID.randomUUID();
        stubEvent(Map.of("firstName", "Jane"), otherTenant);
        when(configRepository.findByIdAndTenantIdAndDeletedFalse(configId, otherTenant))
            .thenReturn(Optional.empty());

        assertThatThrownBy(() -> processingService.processEvent(otherTenant, configId, eventId))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("Ingestion config not found");
        verify(leadService, never()).createLeadInternal(any(), any(), any(), anyMap());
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

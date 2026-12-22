package com.shivang.crm.modules.acquisition.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.shivang.crm.modules.acquisition.config.LeadIngestionConfig;
import com.shivang.crm.modules.acquisition.config.LeadIngestionTransportType;
import com.shivang.crm.modules.acquisition.event.LeadIngestionEvent;
import com.shivang.crm.modules.acquisition.event.LeadIngestionEventStatus;
import com.shivang.crm.modules.acquisition.mapping.LeadIngestionFieldMapping;
import com.shivang.crm.modules.acquisition.mapping.LeadIngestionTargetType;
import com.shivang.crm.modules.acquisition.mapping.LeadIngestionTransformType;
import com.shivang.crm.modules.acquisition.repository.LeadIngestionConfigRepository;
import com.shivang.crm.modules.acquisition.repository.LeadIngestionEventRepository;
import com.shivang.crm.modules.acquisition.repository.LeadIngestionFieldMappingRepository;
import com.shivang.crm.modules.integration.webhook.JsonPathValueExtractor;
import com.shivang.crm.modules.lead.dto.LeadCreateRequest;
import com.shivang.crm.modules.lead.dto.LeadResponse;
import com.shivang.crm.modules.lead.entity.Lead;
import com.shivang.crm.modules.lead.entity.LeadCustomField;
import com.shivang.crm.modules.lead.entity.LeadStatus;
import com.shivang.crm.modules.lead.mapper.LeadMapper;
import com.shivang.crm.modules.lead.mapper.LeadMapperImpl;
import com.shivang.crm.modules.lead.repository.LeadCustomFieldRepository;
import com.shivang.crm.modules.lead.repository.LeadRepository;
import com.shivang.crm.modules.lead.repository.LeadSourceRepository;
import com.shivang.crm.modules.lead.repository.LeadStatusRepository;
import com.shivang.crm.modules.lead.service.LeadService;
import com.shivang.crm.shared.base.BaseEntity;

import tools.jackson.databind.ObjectMapper;

class LeadIngestionCustomDataTraceTest {

    @Test
    void eightCustomFieldsSurviveMappingValidationProcessingMapper() {
        UUID tenantId = UUID.randomUUID();
        UUID configId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        UUID statusId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        UUID leadId = UUID.randomUUID();

        LeadIngestionConfigRepository configRepository = mock(LeadIngestionConfigRepository.class);
        LeadIngestionFieldMappingRepository mappingRepository = mock(LeadIngestionFieldMappingRepository.class);
        LeadIngestionEventRepository eventRepository = mock(LeadIngestionEventRepository.class);
        LeadCustomFieldRepository customFieldRepository = mock(LeadCustomFieldRepository.class);
        LeadSourceRepository sourceRepository = mock(LeadSourceRepository.class);
        LeadStatusRepository statusRepository = mock(LeadStatusRepository.class);
        LeadIngestionSystemActorService systemActorService = mock(LeadIngestionSystemActorService.class);
        LeadService leadService = mock(LeadService.class);
        LeadRepository leadRepository = mock(LeadRepository.class);
        LeadMapper mapper = new LeadMapperImpl();

        LeadIngestionConfig config = LeadIngestionConfig.builder()
            .tenantId(tenantId)
            .name("Direct API")
            .transportType(LeadIngestionTransportType.API)
            .publicKey("acq_test")
            .active(true)
            .build();
        setId(config, configId);
        when(configRepository.findByIdAndTenantIdAndDeletedFalse(configId, tenantId)).thenReturn(Optional.of(config));

        LeadStatus status = LeadStatus.builder().tenantId(tenantId).name("New").build();
        setId(status, statusId);
        when(statusRepository.findDefaultStatusByTenant(tenantId)).thenReturn(Optional.of(status));
        when(statusRepository.findByIdAndTenantId(statusId, tenantId)).thenReturn(Optional.of(status));

        Map<String, Object> rawPayload = new LinkedHashMap<>();
        rawPayload.put("firstName", "Jane");
        rawPayload.put("email", "jane@example.com");
        Map<String, Object> inboundCustom = new LinkedHashMap<>();
        List<LeadIngestionFieldMapping> mappings = new ArrayList<>();
        mappings.add(mapping(tenantId, configId, "firstName", LeadIngestionTargetType.STANDARD_FIELD, "firstName", 0));
        mappings.add(mapping(tenantId, configId, "email", LeadIngestionTargetType.STANDARD_FIELD, "email", 1));
        List<LeadCustomField> customFields = new ArrayList<>();
        for (int i = 1; i <= 8; i++) {
            String key = "custom_field_" + i;
            String source = i % 2 == 0 ? "attributes." + key : key;
            Object value = "value_" + i;
            if (i % 2 == 0) {
                inboundCustom.put(key, value);
            } else {
                rawPayload.put(key, value);
            }
            LeadCustomField field = LeadCustomField.builder()
                .tenantId(tenantId)
                .fieldKey(key)
                .fieldLabel("Custom " + i)
                .fieldType("TEXT")
                .isRequired(false)
                .isActive(true)
                .displayOrder(i)
                .build();
            setId(field, UUID.randomUUID());
            customFields.add(field);
            mappings.add(mapping(tenantId, configId, source, LeadIngestionTargetType.CUSTOM_FIELD, key, i + 1));
        }
        rawPayload.put("attributes", inboundCustom);

        LeadIngestionEvent event = LeadIngestionEvent.builder()
            .tenantId(tenantId)
            .ingestionConfigId(configId)
            .rawPayload(rawPayload)
            .headers(Map.of())
            .status(LeadIngestionEventStatus.RECEIVED)
            .receivedAt(Instant.now())
            .build();
        setId(event, eventId);

        when(mappingRepository.findByTenantIdAndIngestionConfigIdAndDeletedFalseOrderByDisplayOrderAscCreatedAtAsc(tenantId, configId))
            .thenReturn(mappings);
        when(eventRepository.findByIdForUpdate(eventId)).thenReturn(Optional.of(event));
        when(eventRepository.findByIdAndTenantIdAndIngestionConfigIdAndDeletedFalse(eventId, tenantId, configId))
            .thenReturn(Optional.of(event));
        when(eventRepository.save(any(LeadIngestionEvent.class))).thenAnswer(inv -> inv.getArgument(0));
        when(customFieldRepository.findActiveFieldsByTenant(tenantId)).thenReturn(customFields);
        when(customFieldRepository.findByTenantIdOrderByDisplayOrder(tenantId)).thenReturn(customFields);
        when(systemActorService.ensureSystemActor(tenantId)).thenReturn(actorId);
        when(leadService.createLeadInternal(eq(tenantId), eq(actorId), any(LeadCreateRequest.class), anyMap()))
            .thenReturn(LeadResponse.builder().id(leadId).build());

        LeadIngestionMappingService mappingService = new LeadIngestionMappingService(
            configRepository, mappingRepository, eventRepository, mock(LeadIngestionTargetFieldService.class),
            new JsonPathValueExtractor(), new ObjectMapper());
        LeadIngestionValidationService validationService = new LeadIngestionValidationService(
            customFieldRepository, sourceRepository, statusRepository);
        LeadIngestionProcessingService processingService = new LeadIngestionProcessingService(
            eventRepository, configRepository, mappingService, validationService,
            systemActorService, leadService, leadRepository);

        LeadIngestionEvent result = processingService.processEvent(tenantId, configId, eventId);

        assertThat(result.getStatus()).isEqualTo(LeadIngestionEventStatus.PROCESSED);
        ArgumentCaptor<LeadCreateRequest> captor = ArgumentCaptor.forClass(LeadCreateRequest.class);
        verify(leadService).createLeadInternal(eq(tenantId), eq(actorId), captor.capture(), anyMap());
        LeadCreateRequest request = captor.getValue();
        assertThat(request.getCustomData()).hasSize(8).containsEntry("custom_field_1", "value_1");

        Lead entity = mapper.toEntity(request);
        assertThat(entity.getCustomData()).hasSize(8);
        entity.setStatus(status);
        LeadResponse response = mapper.toResponse(entity);
        assertThat(response.getCustomData()).hasSize(8).containsEntry("custom_field_8", "value_8");
    }

    private LeadIngestionFieldMapping mapping(UUID tenantId, UUID configId, String sourcePath,
            LeadIngestionTargetType targetType, String targetField, int order) {
        return LeadIngestionFieldMapping.builder()
            .tenantId(tenantId)
            .ingestionConfigId(configId)
            .sourcePath(sourcePath)
            .targetType(targetType)
            .targetField(targetField)
            .transformType(LeadIngestionTransformType.NONE)
            .required(false)
            .active(true)
            .displayOrder(order)
            .build();
    }

    private static void setId(Object entity, UUID id) {
        ((BaseEntity) entity).setId(id);
    }
}

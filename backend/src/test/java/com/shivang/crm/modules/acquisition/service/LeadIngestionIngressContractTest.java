package com.shivang.crm.modules.acquisition.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpHeaders;

import com.shivang.crm.modules.acquisition.config.LeadIngestionConfig;
import com.shivang.crm.modules.acquisition.config.LeadIngestionTransportType;
import com.shivang.crm.modules.acquisition.dto.LeadIngestionAcceptedResponse;
import com.shivang.crm.modules.acquisition.event.LeadIngestionEvent;
import com.shivang.crm.modules.acquisition.event.LeadIngestionEventStatus;
import com.shivang.crm.modules.acquisition.repository.LeadIngestionConfigRepository;
import com.shivang.crm.modules.acquisition.repository.LeadIngestionEventRepository;
import com.shivang.crm.modules.integration.webhook.HeaderSanitizer;
import com.shivang.crm.shared.base.BaseEntity;
import com.shivang.crm.shared.exception.BusinessException;

import tools.jackson.databind.ObjectMapper;

class LeadIngestionIngressContractTest {

    private LeadIngestionConfigRepository configRepository;
    private LeadIngestionEventRepository eventRepository;
    private LeadIngestionProcessingService processingService;
    private LeadIngestionFailureService failureService;
    private LeadIngestionIngressService service;
    private UUID tenantId;
    private UUID configId;
    private UUID eventId;

    @BeforeEach
    void setUp() {
        configRepository = mock(LeadIngestionConfigRepository.class);
        eventRepository = mock(LeadIngestionEventRepository.class);
        processingService = mock(LeadIngestionProcessingService.class);
        failureService = mock(LeadIngestionFailureService.class);
        service = new LeadIngestionIngressService(
            configRepository,
            eventRepository,
            processingService,
            failureService,
            new HeaderSanitizer(),
            new ObjectMapper());
        tenantId = UUID.randomUUID();
        configId = UUID.randomUUID();
        eventId = UUID.randomUUID();

        when(eventRepository.saveAndFlush(any(LeadIngestionEvent.class))).thenAnswer(inv -> {
            LeadIngestionEvent event = inv.getArgument(0);
            setId(event, eventId);
            return event;
        });
        when(processingService.processEvent(tenantId, configId, eventId)).thenAnswer(inv -> {
            LeadIngestionEvent processed = LeadIngestionEvent.builder()
                .tenantId(tenantId)
                .ingestionConfigId(configId)
                .status(LeadIngestionEventStatus.PROCESSED)
                .receivedAt(Instant.now())
                .processedAt(Instant.now())
                .build();
            setId(processed, eventId);
            return processed;
        });
    }

    private LeadIngestionConfig stubConfig(LeadIngestionTransportType type, String publicKey) {
        LeadIngestionConfig config = LeadIngestionConfig.builder()
            .tenantId(tenantId)
            .name("Source")
            .transportType(type)
            .publicKey(publicKey)
            .active(true)
            .build();
        setId(config, configId);
        when(configRepository.findByPublicKeyAndDeletedFalse(publicKey)).thenReturn(Optional.of(config));
        return config;
    }

    @Test
    void webhookAcceptsJsonObjectAndSanitizesSensitiveHeaders() {
        stubConfig(LeadIngestionTransportType.WEBHOOK, "acq_web");
        HttpHeaders headers = new HttpHeaders();
        headers.add("Authorization", "Bearer very-secret-token");
        headers.add("Idempotency-Key", "idem-1");

        LeadIngestionAcceptedResponse response = service.receive(
            "acq_web",
            "{\"firstName\":\"Web\",\"email\":\"web@example.com\"}",
            headers);

        assertThat(response.getStatus()).isEqualTo(LeadIngestionEventStatus.PROCESSED);

        ArgumentCaptor<LeadIngestionEvent> captor = ArgumentCaptor.forClass(LeadIngestionEvent.class);
        verify(eventRepository).saveAndFlush(captor.capture());
        LeadIngestionEvent saved = captor.getValue();
        assertThat(saved.getTenantId()).isEqualTo(tenantId);
        assertThat(saved.getIngestionConfigId()).isEqualTo(configId);
        assertThat(saved.getRawPayload()).containsEntry("firstName", "Web");
        assertThat(saved.getRawPayload()).containsEntry("email", "web@example.com");
        assertThat(saved.getHeaders()).containsEntry("authorization", "***");
        assertThat(saved.getIdempotencyKey()).isEqualTo("idem-1");
        verify(processingService).processEvent(tenantId, configId, eventId);
    }

    @Test
    void webhookEndpointRejectsDirectApiConfig() {
        stubConfig(LeadIngestionTransportType.API, "acq_api");

        assertThatThrownBy(() -> service.receive("acq_api", "{\"firstName\":\"A\"}", new HttpHeaders()))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("Webhook endpoint is not available");
        verify(eventRepository, never()).saveAndFlush(any());
    }

    @Test
    void directApiEndpointRejectsWebhookConfig() {
        stubConfig(LeadIngestionTransportType.WEBHOOK, "acq_web");

        assertThatThrownBy(() -> service.receiveDirect("acq_web", "{\"firstName\":\"A\"}", new HttpHeaders()))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("Direct API endpoint is not available");
        verify(eventRepository, never()).saveAndFlush(any());
    }

    @Test
    void directApiAcceptsJsonObject() {
        stubConfig(LeadIngestionTransportType.API, "acq_api");

        LeadIngestionAcceptedResponse response = service.receiveDirect(
            "acq_api",
            "{\"firstName\":\"Direct\"}",
            new HttpHeaders());

        assertThat(response.getStatus()).isEqualTo(LeadIngestionEventStatus.PROCESSED);
        verify(processingService).processEvent(tenantId, configId, eventId);
    }

    @Test
    void inactiveEndpointIsRejected() {
        LeadIngestionConfig config = stubConfig(LeadIngestionTransportType.API, "acq_api");
        config.setActive(false);

        assertThatThrownBy(() -> service.receiveDirect("acq_api", "{\"firstName\":\"A\"}", new HttpHeaders()))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("Direct API endpoint is not available");
    }

    @Test
    void invalidJsonIsRejectedBeforeEventCreation() {
        stubConfig(LeadIngestionTransportType.API, "acq_api");

        assertThatThrownBy(() -> service.receiveDirect("acq_api", "not-json", new HttpHeaders()))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("Invalid JSON payload");
        verify(eventRepository, never()).saveAndFlush(any());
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

package com.shivang.crm.modules.acquisition.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.shivang.crm.modules.acquisition.config.LeadIngestionConfig;
import com.shivang.crm.modules.acquisition.config.LeadIngestionTransportType;
import com.shivang.crm.modules.acquisition.dto.LeadIngestionConfigCreateRequest;
import com.shivang.crm.modules.acquisition.dto.LeadIngestionConfigUpdateRequest;
import com.shivang.crm.modules.acquisition.repository.LeadIngestionConfigRepository;
import com.shivang.crm.shared.exception.BusinessException;

class LeadIngestionConfigServiceTest {

    private LeadIngestionConfigRepository repository;
    private LeadIngestionMappingService mappingService;
    private LeadIngestionConfigService service;
    private UUID tenantId;

    @BeforeEach
    void setUp() {
        repository = mock(LeadIngestionConfigRepository.class);
        mappingService = mock(LeadIngestionMappingService.class);
        service = new LeadIngestionConfigService(repository, mappingService);
        tenantId = UUID.randomUUID();
        when(repository.save(any(LeadIngestionConfig.class))).thenAnswer(inv -> inv.getArgument(0));
        when(repository.existsByPublicKey(any())).thenReturn(false);
    }

    @Test
    void createRejectsPublicForm() {
        assertThatThrownBy(() -> service.create(tenantId, LeadIngestionConfigCreateRequest.builder()
            .name("Legacy Form")
            .transportType(LeadIngestionTransportType.FORM)
            .build()))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("FORM")
            .hasMessageContaining("not supported");

        verify(repository, never()).save(any());
    }

    @Test
    void createRejectsPolling() {
        assertThatThrownBy(() -> service.create(tenantId, LeadIngestionConfigCreateRequest.builder()
            .name("Legacy Polling")
            .transportType(LeadIngestionTransportType.POLLING)
            .build()))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("POLLING")
            .hasMessageContaining("not supported");

        verify(repository, never()).save(any());
    }

    @Test
    void createDirectApiIsInactiveByDefaultAndGetsPublicKey() {
        service.create(tenantId, LeadIngestionConfigCreateRequest.builder()
            .name("Direct API")
            .transportType(LeadIngestionTransportType.API)
            .build());

        ArgumentCaptor<LeadIngestionConfig> captor = ArgumentCaptor.forClass(LeadIngestionConfig.class);
        verify(repository).save(captor.capture());
        assertThat(captor.getValue().getTransportType()).isEqualTo(LeadIngestionTransportType.API);
        assertThat(captor.getValue().getActive()).isFalse();
        assertThat(captor.getValue().getPublicKey()).startsWith("acq_");
    }

    @Test
    void createDirectApiActiveIsRejectedWithoutMappings() {
        assertThatThrownBy(() -> service.create(tenantId, LeadIngestionConfigCreateRequest.builder()
            .name("Active Direct API")
            .transportType(LeadIngestionTransportType.API)
            .active(true)
            .build()))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("Cannot activate Direct API source")
            .hasMessageContaining("mapping");

        verify(repository, never()).save(any());
    }

    @Test
    void createWebhookIsActiveByDefault() {
        service.create(tenantId, LeadIngestionConfigCreateRequest.builder()
            .name("Webhook")
            .transportType(LeadIngestionTransportType.WEBHOOK)
            .build());

        ArgumentCaptor<LeadIngestionConfig> captor = ArgumentCaptor.forClass(LeadIngestionConfig.class);
        verify(repository).save(captor.capture());
        assertThat(captor.getValue().getActive()).isTrue();
        assertThat(captor.getValue().getTransportType()).isEqualTo(LeadIngestionTransportType.WEBHOOK);
    }

    @Test
    void existingLegacyFormCanStillBeRenamed() {
        UUID configId = UUID.randomUUID();
        LeadIngestionConfig existing = LeadIngestionConfig.builder()
            .tenantId(tenantId)
            .name("Old Form")
            .transportType(LeadIngestionTransportType.FORM)
            .active(true)
            .publicKey("acq_old")
            .build();
        when(repository.findByIdAndTenantIdAndDeletedFalse(configId, tenantId))
            .thenReturn(Optional.of(existing));

        service.update(tenantId, configId, LeadIngestionConfigUpdateRequest.builder()
            .name("Renamed Form")
            .build());

        assertThat(existing.getName()).isEqualTo("Renamed Form");
        assertThat(existing.getTransportType()).isEqualTo(LeadIngestionTransportType.FORM);
    }

    @Test
    void updateRejectsChangingTypeToUnsupportedForm() {
        UUID configId = UUID.randomUUID();
        LeadIngestionConfig existing = LeadIngestionConfig.builder()
            .tenantId(tenantId)
            .name("Webhook")
            .transportType(LeadIngestionTransportType.WEBHOOK)
            .active(true)
            .publicKey("acq_web")
            .build();
        when(repository.findByIdAndTenantIdAndDeletedFalse(configId, tenantId))
            .thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.update(tenantId, configId, LeadIngestionConfigUpdateRequest.builder()
            .transportType(LeadIngestionTransportType.FORM)
            .build()))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("FORM")
            .hasMessageContaining("not supported");
    }

    @Test
    void activatingDirectApiRequiresValidMapping() {
        UUID configId = UUID.randomUUID();
        LeadIngestionConfig existing = LeadIngestionConfig.builder()
            .tenantId(tenantId)
            .name("Direct API")
            .transportType(LeadIngestionTransportType.API)
            .active(false)
            .publicKey("acq_direct")
            .build();
        when(repository.findByIdAndTenantIdAndDeletedFalse(configId, tenantId))
            .thenReturn(Optional.of(existing));
        org.mockito.Mockito.doThrow(new BusinessException("VALIDATION_ERROR",
            "Cannot activate source. Missing required mapping for CRM field 'firstName'"))
            .when(mappingService).requireActivationReady(tenantId, configId);

        assertThatThrownBy(() -> service.update(tenantId, configId, LeadIngestionConfigUpdateRequest.builder()
            .active(true)
            .build()))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("firstName");
    }

    @Test
    void activatingDirectApiWithValidMappingIsAllowed() {
        UUID configId = UUID.randomUUID();
        LeadIngestionConfig existing = LeadIngestionConfig.builder()
            .tenantId(tenantId)
            .name("Direct API")
            .transportType(LeadIngestionTransportType.API)
            .active(false)
            .publicKey("acq_direct")
            .build();
        when(repository.findByIdAndTenantIdAndDeletedFalse(configId, tenantId))
            .thenReturn(Optional.of(existing));

        service.update(tenantId, configId, LeadIngestionConfigUpdateRequest.builder()
            .active(true)
            .build());

        verify(mappingService).requireActivationReady(tenantId, configId);
        assertThat(existing.getActive()).isTrue();
    }

    @Test
    void activatingLegacyPollingIsRejectedButExistingActiveOneCanBeDeactivated() {
        UUID configId = UUID.randomUUID();
        LeadIngestionConfig inactivePolling = LeadIngestionConfig.builder()
            .tenantId(tenantId)
            .name("Polling")
            .transportType(LeadIngestionTransportType.POLLING)
            .active(false)
            .build();
        when(repository.findByIdAndTenantIdAndDeletedFalse(configId, tenantId))
            .thenReturn(Optional.of(inactivePolling));

        assertThatThrownBy(() -> service.update(tenantId, configId, LeadIngestionConfigUpdateRequest.builder()
            .active(true)
            .build()))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("POLLING")
            .hasMessageContaining("not available for activation");

        LeadIngestionConfig activePolling = LeadIngestionConfig.builder()
            .tenantId(tenantId)
            .name("Polling")
            .transportType(LeadIngestionTransportType.POLLING)
            .active(true)
            .build();
        when(repository.findByIdAndTenantIdAndDeletedFalse(configId, tenantId))
            .thenReturn(Optional.of(activePolling));

        service.update(tenantId, configId, LeadIngestionConfigUpdateRequest.builder()
            .active(false)
            .build());

        assertThat(activePolling.getActive()).isFalse();
    }
}

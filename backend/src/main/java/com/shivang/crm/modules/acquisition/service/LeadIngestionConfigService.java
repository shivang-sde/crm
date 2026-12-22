package com.shivang.crm.modules.acquisition.service;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.shivang.crm.modules.acquisition.config.LeadIngestionConfig;
import com.shivang.crm.modules.acquisition.config.LeadIngestionTransportType;
import com.shivang.crm.modules.acquisition.dto.LeadIngestionConfigCreateRequest;
import com.shivang.crm.modules.acquisition.dto.LeadIngestionConfigResponse;
import com.shivang.crm.modules.acquisition.dto.LeadIngestionConfigUpdateRequest;
import com.shivang.crm.modules.acquisition.repository.LeadIngestionConfigRepository;
import com.shivang.crm.shared.exception.BusinessException;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class LeadIngestionConfigService {

    private static final String INBOUND_PATH_PREFIX = "/api/v1/public/acquisition/";
    private static final String FORM_INBOUND_PATH_PREFIX = "/api/v1/public/forms/";
    private static final String DIRECT_INBOUND_PATH_PREFIX = "/api/v1/public/direct/";
    private static final String PUBLIC_KEY_PREFIX = "acq_";
    private static final int RANDOM_BYTES_LENGTH = 18;
    private static final int MAX_KEY_GENERATION_ATTEMPTS = 10;
    private static final Set<LeadIngestionTransportType> SUPPORTED_CREATE_TYPES = EnumSet.of(
        LeadIngestionTransportType.WEBHOOK,
        LeadIngestionTransportType.API,
        LeadIngestionTransportType.IMPORT);

    private final LeadIngestionConfigRepository leadIngestionConfigRepository;
    private final LeadIngestionMappingService leadIngestionMappingService;
    private final SecureRandom secureRandom = new SecureRandom();

    public LeadIngestionConfigResponse create(UUID tenantId, LeadIngestionConfigCreateRequest request) {
        log.info("Creating lead ingestion config for tenant: {}", tenantId);

        validateNameIfProvided(request.getName());
        requireSupportedCreateType(request.getTransportType());

        boolean defaultActive = request.getTransportType() == LeadIngestionTransportType.API
            ? Boolean.FALSE
            : Boolean.TRUE;
        boolean active = request.getActive() != null ? request.getActive() : defaultActive;
        if (request.getTransportType() == LeadIngestionTransportType.API && active) {
            throw new BusinessException(
                "VALIDATION_ERROR",
                "Cannot activate Direct API source. Add field mappings for all required CRM fields first.");
        }

        LeadIngestionConfig entity = LeadIngestionConfig.builder()
            .tenantId(tenantId)
            .name(request.getName().trim())
            .transportType(request.getTransportType())
            .active(active)
            .settings(request.getSettings())
            .build();

        ensurePublicKey(entity);

        LeadIngestionConfig saved = leadIngestionConfigRepository.save(entity);
        return toResponse(saved);
    }

    @Transactional(readOnly = true)
    public List<LeadIngestionConfigResponse> list(UUID tenantId) {
        List<LeadIngestionConfig> configs =
            leadIngestionConfigRepository.findByTenantIdAndDeletedFalseOrderByCreatedAtDesc(tenantId);

        return configs.stream().map(this::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public LeadIngestionConfigResponse getById(UUID tenantId, UUID id) {
        LeadIngestionConfig config = findByIdAndTenant(tenantId, id);
        return toResponse(config);
    }

    public LeadIngestionConfigResponse update(UUID tenantId, UUID id, LeadIngestionConfigUpdateRequest request) {
        log.info("Updating lead ingestion config: {} for tenant: {}", id, tenantId);

        LeadIngestionConfig config = findByIdAndTenant(tenantId, id);
        LeadIngestionTransportType previousTransportType = config.getTransportType();
        boolean previousActive = Boolean.TRUE.equals(config.getActive());

        if (request.getName() != null) {
            validateNameIfProvided(request.getName());
            config.setName(request.getName().trim());
        }

        if (request.getTransportType() != null) {
            if (request.getTransportType() != previousTransportType) {
                requireSupportedCreateType(request.getTransportType());
                config.setTransportType(request.getTransportType());
            }
        }

        if (request.getActive() != null) {
            config.setActive(request.getActive());
        }

        if (request.getSettings() != null) {
            config.setSettings(request.getSettings());
        }

        boolean willBeActive = Boolean.TRUE.equals(config.getActive());
        boolean activating = willBeActive && !previousActive;
        if (activating && !SUPPORTED_CREATE_TYPES.contains(config.getTransportType())) {
            throw new BusinessException(
                "VALIDATION_ERROR",
                "Transport type " + config.getTransportType() + " is not available for activation. Supported types: WEBHOOK, API, IMPORT.");
        }
        boolean wasActiveApi = previousTransportType == LeadIngestionTransportType.API && previousActive;
        boolean willBeApi = config.getTransportType() == LeadIngestionTransportType.API;
        if (willBeApi && willBeActive && !wasActiveApi) {
            leadIngestionMappingService.requireActivationReady(tenantId, id);
        }

        if (isPublicTransport(config.getTransportType())
            && (config.getPublicKey() == null || config.getPublicKey().isBlank())) {
            config.setPublicKey(generateUniquePublicKey());
        }

        LeadIngestionConfig updated = leadIngestionConfigRepository.save(config);
        return toResponse(updated);
    }

    public void softDelete(UUID tenantId, UUID id, UUID userId) {
        log.info("Soft deleting lead ingestion config: {} for tenant: {}", id, tenantId);

        LeadIngestionConfig config = findByIdAndTenant(tenantId, id);
        config.softDelete(userId);
        config.setActive(false);
        leadIngestionConfigRepository.save(config);
    }

    private LeadIngestionConfig findByIdAndTenant(UUID tenantId, UUID id) {
        return leadIngestionConfigRepository
            .findByIdAndTenantIdAndDeletedFalse(id, tenantId)
            .orElseThrow(() -> new BusinessException("NOT_FOUND", "Lead ingestion configuration not found"));
    }

    private void validateNameIfProvided(String name) {
        if (name == null || name.isBlank()) {
            throw new BusinessException("VALIDATION_ERROR", "Configuration name is required");
        }
    }

    private void requireSupportedCreateType(LeadIngestionTransportType transportType) {
        if (transportType == null) {
            throw new BusinessException("VALIDATION_ERROR", "Transport type is required");
        }
        if (!SUPPORTED_CREATE_TYPES.contains(transportType)) {
            throw new BusinessException(
                "VALIDATION_ERROR",
                "Transport type " + transportType + " is not supported for new acquisition integrations. Supported types: WEBHOOK, API, IMPORT.");
        }
    }

    private void ensurePublicKey(LeadIngestionConfig config) {
        if (isPublicTransport(config.getTransportType())
            && (config.getPublicKey() == null || config.getPublicKey().isBlank())) {
            config.setPublicKey(generateUniquePublicKey());
        }
    }

    private boolean isPublicTransport(LeadIngestionTransportType type) {
        return type == LeadIngestionTransportType.WEBHOOK
            || type == LeadIngestionTransportType.FORM
            || type == LeadIngestionTransportType.API;
    }

    private String generateUniquePublicKey() {
        for (int attempt = 0; attempt < MAX_KEY_GENERATION_ATTEMPTS; attempt++) {
            byte[] randomBytes = new byte[RANDOM_BYTES_LENGTH];
            secureRandom.nextBytes(randomBytes);

            String candidate = PUBLIC_KEY_PREFIX
                + Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);

            if (!leadIngestionConfigRepository.existsByPublicKey(candidate)) {
                return candidate;
            }
        }

        throw new BusinessException("KEY_GENERATION_FAILED", "Unable to generate a unique public key");
    }

    private LeadIngestionConfigResponse toResponse(LeadIngestionConfig config) {
        String inboundPath = null;
        if (config.getPublicKey() != null && !config.getPublicKey().isBlank()) {
            if (config.getTransportType() == LeadIngestionTransportType.FORM) {
                inboundPath = FORM_INBOUND_PATH_PREFIX + config.getPublicKey();
            } else if (config.getTransportType() == LeadIngestionTransportType.API) {
                inboundPath = DIRECT_INBOUND_PATH_PREFIX + config.getPublicKey();
            } else {
                inboundPath = INBOUND_PATH_PREFIX + config.getPublicKey();
            }
        }

        return LeadIngestionConfigResponse.builder()
            .id(config.getId())
            .name(config.getName())
            .transportType(config.getTransportType())
            .publicKey(config.getPublicKey())
            .inboundPath(inboundPath)
            .active(config.getActive())
            .settings(config.getSettings())
            .createdAt(config.getCreatedAt())
            .updatedAt(config.getUpdatedAt())
            .build();
    }
}
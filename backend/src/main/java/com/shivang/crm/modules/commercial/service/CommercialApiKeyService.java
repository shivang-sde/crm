package com.shivang.crm.modules.commercial.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.shivang.crm.modules.commercial.entity.CommercialApiKey;
import com.shivang.crm.modules.commercial.repository.CommercialApiKeyRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class CommercialApiKeyService {

    private final CommercialApiKeyRepository repository;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final int KEY_BYTES = 32;

    /**
     * Scope granted when the caller does not specify one. The admin key endpoints
     * delegate without a scope, and commercial_integration_api_keys.scope is NOT NULL.
     * 'directory-read' is the only scope the integration currently issues.
     */
    public static final String DEFAULT_SCOPE = "directory-read";

    public static String sha256Hex(String raw) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    public static String prefix(String raw) {
        return raw.length() >= 8 ? raw.substring(0, 8) : raw;
    }

    @Transactional
    public GeneratedKey generateOrRotate(UUID tenantId, String scope) {
        String effectiveScope = (scope == null || scope.isBlank()) ? DEFAULT_SCOPE : scope;
        String rawKey = generateRawKey();
        String hash = sha256Hex(rawKey);
        String pfx = prefix(rawKey);

        CommercialApiKey existing = repository.findByTenantId(tenantId).orElse(null);
        if (existing != null) {
            existing.setKeyHash(hash);
            existing.setKeyPrefix(pfx);
            existing.setScope(effectiveScope);
            existing.setIsActive(true);
            repository.save(existing);
            log.info("Rotated commercial API key for tenant {}", tenantId);
        } else {
            CommercialApiKey key = CommercialApiKey.builder()
                .tenantId(tenantId)
                .keyHash(hash)
                .keyPrefix(pfx)
                .scope(effectiveScope)
                .isActive(true)
                .build();
            repository.save(key);
            log.info("Generated commercial API key for tenant {}", tenantId);
        }
        return new GeneratedKey(rawKey, pfx);
    }

    private String generateRawKey() {
        byte[] bytes = new byte[KEY_BYTES];
        SECURE_RANDOM.nextBytes(bytes);
        // 32 bytes => 64 hex chars
        return HexFormat.of().formatHex(bytes);
    }

    @Transactional(readOnly = true)
    public Optional<CommercialApiKey> validate(String rawKey, String expectedScope) {
        if (rawKey == null || rawKey.isBlank()) return Optional.empty();
        String hash = sha256Hex(rawKey.trim());
        // Direct hash lookup (prefix optimization optional)
        Optional<CommercialApiKey> maybe = repository.findByKeyHashAndIsActiveTrue(hash);
        if (maybe.isEmpty()) return Optional.empty();
        if (expectedScope != null && !expectedScope.equals(maybe.get().getScope())) {
            log.warn("Scope mismatch for API key validation: expected={}, actual={}", expectedScope, maybe.get().getScope());
            return Optional.empty();
        }
        return maybe;
    }

    public record GeneratedKey(String rawKey, String prefix) {}
}

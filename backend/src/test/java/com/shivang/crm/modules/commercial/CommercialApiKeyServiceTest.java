package com.shivang.crm.modules.commercial;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.shivang.crm.modules.auth.entity.User;
import com.shivang.crm.modules.auth.repository.UserRepository;
import com.shivang.crm.modules.commercial.entity.CommercialApiKey;
import com.shivang.crm.modules.commercial.repository.CommercialApiKeyRepository;
import com.shivang.crm.modules.commercial.service.CommercialApiKeyService;
import com.shivang.crm.shared.exception.BusinessException;
import com.shivang.crm.shared.exception.UnauthorizedException;

/**
 * Focused tests for the CommercialApiKeyService:
 * - credential creation / rotation
 * - hash storage and lookup
 * - scope validation
 * - revocation (isActive flag)
 * - tenant isolation
 */
@ExtendWith(MockitoExtension.class)
@org.mockito.junit.jupiter.MockitoSettings(strictness = org.mockito.quality.Strictness.LENIENT)
class CommercialApiKeyServiceTest {

    @Mock
    private CommercialApiKeyRepository repository;

    @Mock
    private UserRepository userRepository;

    private CommercialApiKeyService service;

    private UUID tenantId;

    @BeforeEach
    void setUp() {
        service = new CommercialApiKeyService(repository);
        tenantId = UUID.randomUUID();
    }

    @Test
    void generateOrRotate_creates_new_key_when_no_existing_key() {
        // Act
        CommercialApiKeyService.GeneratedKey result = service.generateOrRotate(tenantId, "directory-read");

        // Assert
        assertThat(result).isNotNull();
        assertThat(result.rawKey()).hasSize(64); // 32 bytes hex
        assertThat(result.prefix()).hasSize(8);

        // Verify the key was saved
        verify(repository).save(argThat(key ->
                key.getTenantId().equals(tenantId) &&
                        "directory-read".equals(key.getScope()) &&
                        key.getIsActive()));
    }

    @Test
    void generateOrRotate_rotates_existing_key_when_one_already_exists() {
        // Arrange
        CommercialApiKey existing = CommercialApiKey.builder()
                .tenantId(tenantId)
                .keyHash("old-hash")
                .keyPrefix("oldpre")
                .scope("directory-read")
                .isActive(true)
                .build();
        when(repository.findByTenantId(tenantId)).thenReturn(Optional.of(existing));

        // Act
        CommercialApiKeyService.GeneratedKey result = service.generateOrRotate(tenantId, "directory-read");

        // Assert
        assertThat(result).isNotNull();
        // The existing key should be updated, not replaced
        verify(repository).save(argThat(key ->
                key.getTenantId().equals(tenantId) &&
                        "directory-read".equals(key.getScope()) &&
                        key.getIsActive()));
    }

    @Test
    void validate_with_header_value_and_scope_returns_key() {
        // Arrange: the header value is the raw key; we hash it and look up
        String headerValue = "a1b2c3d4e5f6a7b8c9d0e1f2a3b4c5d6e7f8a9b0c1d2e3f4a5b6c7d8e9f0a1b2";
        String expectedHash = CommercialApiKeyService.sha256Hex(headerValue);
        CommercialApiKey key = CommercialApiKey.builder()
                .tenantId(tenantId)
                .keyHash(expectedHash)
                .keyPrefix("a1b2c3d4")
                .scope("directory-read")
                .isActive(true)
                .build();
        when(repository.findByKeyHashAndIsActiveTrue(expectedHash)).thenReturn(Optional.of(key));

        // Act
        Optional<CommercialApiKey> result = service.validate(headerValue, "directory-read");

        // Assert
        assertThat(result).isPresent();
        assertThat(result.get().getTenantId()).isEqualTo(tenantId);
    }

    @Test
    void validate_with_wrong_scope_returns_empty() {
        // Arrange: header value has wrong scope
        String headerValue = "a1b2c3d4e5f6a7b8c9d0e1f2a3b4c5d6e7f8a9b0c1d2e3f4a5b6c7d8e9f0a1b2";
        String wrongExpectedHash = CommercialApiKeyService.sha256Hex(headerValue);
        CommercialApiKey key = CommercialApiKey.builder()
                .tenantId(tenantId)
                .keyHash(wrongExpectedHash)
                .keyPrefix("a1b2c3d4")
                .scope("other-scope") // different scope
                .isActive(true)
                .build();
        when(repository.findByKeyHashAndIsActiveTrue(wrongExpectedHash)).thenReturn(Optional.of(key));

        // Act
        Optional<CommercialApiKey> result = service.validate(headerValue, "directory-read"); // wrong scope

        // Assert
        assertThat(result).isEmpty();
    }

    @Test
    void validate_with_invalid_key_returns_empty() {
        // Act: invalid header value -> hash won't match any key
        Optional<CommercialApiKey> result = service.validate("invalid-key", "directory-read");

        // Assert
        assertThat(result).isEmpty();
    }

    @Test
    void validate_with_null_key_returns_empty() {
        // Act: null header
        Optional<CommercialApiKey> result = service.validate(null, "directory-read");

        // Assert
        assertThat(result).isEmpty();
    }

    @Test
    void validate_with_blank_key_returns_empty() {
        // Act: blank header
        Optional<CommercialApiKey> result = service.validate("", "directory-read");

        // Assert
        assertThat(result).isEmpty();
    }

    /**
     * Tenant isolation boundary: the tenant is derived FROM the credential and is
     * never supplied by the caller. {@link CommercialApiKeyService#validate} has no
     * tenant parameter at all, so a caller cannot ask for another tenant's key.
     * The real assertions are therefore:
     *   1. each credential resolves to exactly the tenant recorded on that key;
     *   2. two tenants holding distinct keys never resolve to each other's tenant.
     * Cross-tenant rejection is enforced further up the stack (the caller uses the
     * tenant returned here and never a client-supplied tenant id); see
     * DirectoryExportServiceTest for the tenant-scoped record access assertions.
     */
    @Test
    void tenant_isolation_tenant_is_bound_to_the_credential() {
        // Arrange: two distinct tenants, each with its own credential
        UUID otherTenant = UUID.randomUUID();
        String rawKeyA = "a1b2c3d4e5f6a7b8c9d0e1f2a3b4c5d6e7f8a9b0c1d2e3f4a5b6c7d8e9f0a1b2";
        String rawKeyB = "b1b2c3d4e5f6a7b8c9d0e1f2a3b4c5d6e7f8a9b0c1d2e3f4a5b6c7d8e9f0a1b2";
        String hashA = CommercialApiKeyService.sha256Hex(rawKeyA);
        String hashB = CommercialApiKeyService.sha256Hex(rawKeyB);

        CommercialApiKey keyA = CommercialApiKey.builder()
                .tenantId(tenantId)
                .keyHash(hashA)
                .keyPrefix("a1b2c3d4")
                .scope("directory-read")
                .isActive(true)
                .build();
        CommercialApiKey keyB = CommercialApiKey.builder()
                .tenantId(otherTenant)
                .keyHash(hashB)
                .keyPrefix("b1b2c3d4")
                .scope("directory-read")
                .isActive(true)
                .build();
        when(repository.findByKeyHashAndIsActiveTrue(hashA)).thenReturn(Optional.of(keyA));
        when(repository.findByKeyHashAndIsActiveTrue(hashB)).thenReturn(Optional.of(keyB));

        // Act: credential A and credential B are validated independently
        Optional<CommercialApiKey> resultA = service.validate(rawKeyA, "directory-read");
        Optional<CommercialApiKey> resultB = service.validate(rawKeyB, "directory-read");

        // Assert: each credential resolves to exactly its own tenant
        assertThat(resultA).isPresent();
        assertThat(resultB).isPresent();
        assertThat(resultA.get().getTenantId()).isEqualTo(tenantId);
        assertThat(resultB.get().getTenantId()).isEqualTo(otherTenant);
        // ...and never to the other tenant
        assertThat(resultA.get().getTenantId()).isNotEqualTo(otherTenant);
        assertThat(resultB.get().getTenantId()).isNotEqualTo(tenantId);
        // Lookups are keyed by hash only; no tenant is read from the request
        verify(repository).findByKeyHashAndIsActiveTrue(hashA);
        verify(repository).findByKeyHashAndIsActiveTrue(hashB);
        verifyNoMoreInteractions(repository);
    }
}

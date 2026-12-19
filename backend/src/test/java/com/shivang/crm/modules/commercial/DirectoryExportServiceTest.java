package com.shivang.crm.modules.commercial;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import com.shivang.crm.modules.auth.entity.User;
import com.shivang.crm.modules.auth.repository.UserRepository;
import com.shivang.crm.modules.commercial.dto.DirectoryExportResponse;
import com.shivang.crm.modules.commercial.entity.CommercialApiKey;
import com.shivang.crm.modules.commercial.entity.SnapshotRecord;
import com.shivang.crm.modules.commercial.repository.CommercialApiKeyRepository;
import com.shivang.crm.modules.commercial.repository.SnapshotRecordRepository;
import com.shivang.crm.modules.commercial.service.CommercialApiKeyService;
import com.shivang.crm.modules.commercial.service.DirectoryExportService;
import com.shivang.crm.modules.rbac.repository.UserRoleRepository;
import com.shivang.crm.shared.exception.UnauthorizedException;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;

/**
 * Focused, mocked tests for DirectoryExportService snapshot behavior.
 *
 * These tests run without a database and therefore do NOT prove commit or
 * rollback semantics; those are guaranteed by Spring's @Transactional proxy on
 * the real service and would require a database-backed test.
 */
@ExtendWith(MockitoExtension.class)
class DirectoryExportServiceTest {

    private static final String SCOPE = "directory-read";
    private static final String HEADER = "raw-api-key";

    @Mock
    private UserRepository userRepository;

    @Mock
    private CommercialApiKeyRepository apiKeyRepository;

    @Mock
    private SnapshotRecordRepository snapshotRecordRepository;

    @Mock
    private UserRoleRepository userRoleRepository;

    @Mock
    private EntityManager entityManager;

    private DirectoryExportService service;
    private UUID tenantId;

    @BeforeEach
    void setUp() {
        service = new DirectoryExportService(userRepository, apiKeyRepository,
                snapshotRecordRepository, userRoleRepository, entityManager);
        tenantId = UUID.randomUUID();
        String hash = CommercialApiKeyService.sha256Hex(HEADER);
        when(apiKeyRepository.findByKeyHashAndIsActiveTrue(hash))
                .thenReturn(Optional.of(CommercialApiKey.builder()
                        .tenantId(tenantId)
                        .scope(SCOPE)
                        .isActive(true)
                        .build()));
    }

    private Query jobStateQuery() {
        Query query = mock(Query.class);
        when(entityManager.createNativeQuery(anyString())).thenReturn(query);
        when(query.executeUpdate()).thenReturn(1);
        return query;
    }

    private SnapshotRecord record(String snapshotId, UUID userId, String lifecycle) {
        return SnapshotRecord.builder()
                .id(UUID.randomUUID())
                .snapshotId(snapshotId)
                .tenantId(tenantId)
                .sourceUserId(userId.toString())
                .lifecycleStatus(lifecycle)
                .sourceUpdatedAt(Instant.parse("2026-01-01T00:00:00Z"))
                .exportOrder(0)
                .build();
    }

    @Test
    void firstPageMaterializesSnapshotAndReturnsRecords() {
        jobStateQuery();

        User user = mock(User.class);
        when(user.getId()).thenReturn(UUID.randomUUID());
        when(user.getIsActive()).thenReturn(true);
        when(user.isDeleted()).thenReturn(false);
        when(user.getUpdatedAt()).thenReturn(Instant.parse("2026-01-01T00:00:00Z"));
        when(userRepository.findByTenantIdOrderByIdAsc(tenantId)).thenReturn(List.of(user));
        when(snapshotRecordRepository.saveAll(any())).thenReturn(List.of());

        when(snapshotRecordRepository.findByTenantIdAndSnapshotId(eq(tenantId), anyString(), any(Pageable.class)))
                .thenAnswer(inv -> {
                    String snapshotId = inv.getArgument(1);
                    SnapshotRecord rec = record(snapshotId, UUID.randomUUID(), "active");
                    return new PageImpl<>(List.of(rec), PageRequest.of(0, 500), 1);
                });
        when(snapshotRecordRepository.countByTenantIdAndSnapshotId(eq(tenantId), anyString())).thenReturn(1L);

        DirectoryExportResponse response = service.exportDirectory(
                HEADER, SCOPE, null, Pageable.unpaged());

        assertThat(response.getSnapshotId()).isNotBlank();
        assertThat(response.getRecords()).hasSize(1);
        assertThat(response.getSnapshotComplete()).isTrue();
        assertThat(response.getHasMore()).isFalse();

        // Records are materialized for the freshly generated snapshot of this tenant only.
        ArgumentCaptor<Iterable<SnapshotRecord>> captor = ArgumentCaptor.forClass(Iterable.class);
        verify(snapshotRecordRepository).saveAll(captor.capture());
        List<SnapshotRecord> saved = (List<SnapshotRecord>) captor.getValue();
        assertThat(saved).hasSize(1);
        assertThat(saved.get(0).getSnapshotId()).isEqualTo(response.getSnapshotId());
        assertThat(saved.get(0).getTenantId()).isEqualTo(tenantId);
    }

    @Test
    void lifecycleStatesArePreservedInMaterializedRecords() {
        jobStateQuery();

        User active = mock(User.class);
        when(active.getId()).thenReturn(UUID.randomUUID());
        when(active.getIsActive()).thenReturn(true);
        when(active.isDeleted()).thenReturn(false);
        when(active.getUpdatedAt()).thenReturn(Instant.parse("2026-01-01T00:00:00Z"));

        User inactive = mock(User.class);
        when(inactive.getId()).thenReturn(UUID.randomUUID());
        when(inactive.getIsActive()).thenReturn(false);
        when(inactive.isDeleted()).thenReturn(false);
        when(inactive.getUpdatedAt()).thenReturn(Instant.parse("2026-01-02T00:00:00Z"));

        User deleted = mock(User.class);
        when(deleted.getId()).thenReturn(UUID.randomUUID());
        when(deleted.isDeleted()).thenReturn(true);
        when(deleted.getUpdatedAt()).thenReturn(Instant.parse("2026-01-03T00:00:00Z"));

        when(userRepository.findByTenantIdOrderByIdAsc(tenantId)).thenReturn(List.of(active, inactive, deleted));
        when(snapshotRecordRepository.saveAll(any())).thenReturn(List.of());
        when(snapshotRecordRepository.findByTenantIdAndSnapshotId(eq(tenantId), anyString(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 500), 0));
        when(snapshotRecordRepository.countByTenantIdAndSnapshotId(eq(tenantId), anyString())).thenReturn(3L);

        service.exportDirectory(HEADER, SCOPE, null, Pageable.unpaged());

        ArgumentCaptor<Iterable<SnapshotRecord>> captor = ArgumentCaptor.forClass(Iterable.class);
        verify(snapshotRecordRepository).saveAll(captor.capture());
        List<SnapshotRecord> saved = (List<SnapshotRecord>) captor.getValue();

        assertThat(saved).extracting(SnapshotRecord::getLifecycleStatus)
                .containsExactly("active", "inactive", "deleted");
        assertThat(saved).extracting(SnapshotRecord::getExportOrder)
                .containsExactly(0, 1, 2);
    }

    @Test
    void materializationFailurePropagatesAndNoPageIsRead() {
        jobStateQuery();

        User user = mock(User.class);
        when(user.getId()).thenReturn(UUID.randomUUID());
        when(user.isDeleted()).thenReturn(false);
        when(user.getIsActive()).thenReturn(true);
        when(user.getUpdatedAt()).thenReturn(Instant.parse("2026-01-01T00:00:00Z"));
        when(userRepository.findByTenantIdOrderByIdAsc(tenantId)).thenReturn(List.of(user));
        when(snapshotRecordRepository.saveAll(any())).thenThrow(new IllegalStateException("write failed"));

        assertThatThrownBy(() -> service.exportDirectory(HEADER, SCOPE, null, Pageable.unpaged()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("write failed");

        // Materialization aborted: the page query is never reached. Transaction
        // rollback of the job state and records is provided by @Transactional.
        verify(snapshotRecordRepository, never())
                .findByTenantIdAndSnapshotId(any(), anyString(), any(Pageable.class));
    }

    @Test
    void continuationIsScopedToTheRequestedSnapshot() {
        Query validation = mock(Query.class);
        when(entityManager.createNativeQuery(anyString())).thenReturn(validation);
        when(validation.getResultList()).thenReturn(List.of("active"));
        when(validation.executeUpdate()).thenReturn(1);

        String snapshotId = UUID.randomUUID().toString();
        UUID userId = UUID.randomUUID();
        when(snapshotRecordRepository.findByTenantIdAndSnapshotId(eq(tenantId), eq(snapshotId), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(record(snapshotId, userId, "inactive")),
                        PageRequest.of(1, 500), 1));
        when(snapshotRecordRepository.countByTenantIdAndSnapshotId(tenantId, snapshotId)).thenReturn(1L);

        DirectoryExportResponse response = service.exportDirectory(
                HEADER, SCOPE, snapshotId, PageRequest.of(1, 500));

        assertThat(response.getSnapshotId()).isEqualTo(snapshotId);
        assertThat(response.getRecords()).hasSize(1);
        // The query is bound to both tenant and the exact snapshot id.
        ArgumentCaptor<Pageable> pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
        verify(snapshotRecordRepository, times(1))
                .findByTenantIdAndSnapshotId(eq(tenantId), eq(snapshotId), pageableCaptor.capture());
        assertThat(pageableCaptor.getValue().getPageNumber()).isEqualTo(1);
        assertThat(pageableCaptor.getValue().getPageSize()).isEqualTo(500);
        // No new materialization or state insert happens for a continuation page.
        verify(userRepository, never()).findByTenantIdOrderByIdAsc(any());
    }

    @Test
    void unknownOrCrossTenantSnapshotIsRejected() {
        Query validation = mock(Query.class);
        when(entityManager.createNativeQuery(anyString())).thenReturn(validation);
        when(validation.getResultList()).thenReturn(List.of());

        assertThatThrownBy(() -> service.exportDirectory(
                HEADER, SCOPE, UUID.randomUUID().toString(), PageRequest.of(1, 500)))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("not found or expired");

        verify(snapshotRecordRepository, never())
                .findByTenantIdAndSnapshotId(any(), anyString(), any(Pageable.class));
    }

    @Test
    void inactiveSnapshotIsRejected() {
        Query validation = mock(Query.class);
        when(entityManager.createNativeQuery(anyString())).thenReturn(validation);
        when(validation.getResultList()).thenReturn(List.of("completed"));

        assertThatThrownBy(() -> service.exportDirectory(
                HEADER, SCOPE, UUID.randomUUID().toString(), PageRequest.of(1, 500)))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("no longer active");
    }

    @Test
    void continuationWithoutSnapshotIdIsRejected() {
        assertThatThrownBy(() -> service.exportDirectory(
                HEADER, SCOPE, null, PageRequest.of(1, 500)))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("snapshotId is required");
    }
}

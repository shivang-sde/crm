package com.shivang.crm.modules.commercial.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.shivang.crm.modules.auth.entity.User;
import com.shivang.crm.modules.auth.repository.UserRepository;
import com.shivang.crm.modules.commercial.dto.DirectoryExportRecord;
import com.shivang.crm.modules.commercial.dto.DirectoryExportResponse;
import com.shivang.crm.modules.commercial.entity.CommercialApiKey;
import com.shivang.crm.modules.commercial.entity.SnapshotRecord;
import com.shivang.crm.modules.commercial.repository.CommercialApiKeyRepository;
import com.shivang.crm.modules.commercial.repository.SnapshotRecordRepository;
import com.shivang.crm.modules.rbac.repository.UserRoleRepository;
import com.shivang.crm.shared.exception.UnauthorizedException;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.time.Instant;

/**
 * Export CRM users as a paginated, tenant-scoped directory snapshot.
 *
 * Snapshot consistency (Phase 3.7-C):
 *   - When the export snapshot starts (page 0), user records are materialized
 *     into crm_export_snapshot_records, freezing their lifecycle state as of
 *     that moment.
 *   - The snapshot ID is generated once per export invocation and persisted in
 *     crm_export_job_state.
 *   - The snapshot is bound to exactly one CRM tenant (via the API key's tenantId).
 *   - Pagination occurs over the materialized records with deterministic ordering
 *     (export_order ASC), guaranteeing the same logical dataset across all pages.
 *   - The continuation cursor is the snapshot ID; every page query is scoped by
 *     both tenant ID and snapshot ID, so no cursor can read another snapshot or
 *     another tenant's records.
 *   - snapshotComplete is true ONLY on the final page (where hasMore is false).
 *   - Partial failures must never declare completion.
 *   - Never infer missing records from incomplete/partial snapshots.
 *   - Max page size 500, stable order by export_order ASC.
 *   - Old snapshots are retained for safe retry; new snapshots start fresh.
 *
 * Transaction (Phase 3.7-E.6):
 *   - This method writes snapshot state and snapshot records, so it runs in a
 *     normal read-write transaction. Materialization and snapshot state commit
 *     together, and a failure rolls both back.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class DirectoryExportService {

    private static final int MAX_PAGE_SIZE = 500;

    private final UserRepository userRepository;
    private final CommercialApiKeyRepository apiKeyRepository;
    private final SnapshotRecordRepository snapshotRecordRepository;
    private final UserRoleRepository userRoleRepository;
    private final EntityManager entityManager;

    /** {@inheritDoc} */
    @Transactional
    public DirectoryExportResponse exportDirectory(
            String apiKeyHeader,
            String expectedScope,
            String snapshotId,
            Pageable pageable) {

        // ---- 1. Reject missing header immediately ----
        if (apiKeyHeader == null || apiKeyHeader.isBlank()) {
            throw new UnauthorizedException("DIRECTORY_EXPORT_UNAUTHORIZED", "Missing X-CRM-Directory-Key header");
        }

        // ---- 2. Derive hash and look up the key ----
        String keyHash = CommercialApiKeyService.sha256Hex(apiKeyHeader);
        Optional<CommercialApiKey> keyOpt = apiKeyRepository.findByKeyHashAndIsActiveTrue(keyHash);
        if (keyOpt.isEmpty()) {
            throw new UnauthorizedException("DIRECTORY_EXPORT_UNAUTHORIZED", "Invalid or revoked API key for directory export");
        }

        // ---- 3. Scope check ----
        if (!expectedScope.equals(keyOpt.get().getScope())) {
            log.warn("Scope mismatch for directory export: expected={}, actual={}",
                    expectedScope, keyOpt.get().getScope());
            throw new UnauthorizedException("DIRECTORY_EXPORT_UNAUTHORIZED", "Scope mismatch for directory export credential");
        }

        UUID tenantId = keyOpt.get().getTenantId();
        log.info("Directory export initiated for tenant {} (scope={})", tenantId, expectedScope);

        // ---- 4. Page window ----
        int pageNumber = pageable.isUnpaged() ? 0 : Math.max(pageable.getPageNumber(), 0);
        int requestedSize = pageable.isUnpaged() ? MAX_PAGE_SIZE : pageable.getPageSize();
        int effectivePageSize = requestedSize <= 0 ? MAX_PAGE_SIZE : Math.min(requestedSize, MAX_PAGE_SIZE);

        // ---- 5. Snapshot management ----
        boolean newSnapshot = snapshotId == null || snapshotId.isBlank();
        if (newSnapshot) {
            if (pageNumber != 0) {
                throw new UnauthorizedException("DIRECTORY_SNAPSHOT_INVALID", "snapshotId is required to continue an export");
            }
            snapshotId = UUID.randomUUID().toString();
            // Persist the snapshot state first so the snapshot identity exists
            // before its records reference it.
            persistSnapshotState(snapshotId, tenantId, null, effectivePageSize);
            // Materialize the snapshot: freeze records for this export invocation.
            materializeSnapshotRecords(snapshotId, tenantId);
            log.info("Materialized snapshot {} for tenant {}", snapshotId, tenantId);
        } else {
            validateCursorAgainstSnapshot(snapshotId, tenantId);
        }

        // ---- 6. Fetch records from the materialized snapshot (tenant + snapshot scoped) ----
        Pageable pageRequest = PageRequest.of(pageNumber, effectivePageSize,
                Sort.by(Sort.Order.asc("exportOrder"), Sort.Order.asc("id")));
        Page<SnapshotRecord> snapshotPage = snapshotRecordRepository
                .findByTenantIdAndSnapshotId(tenantId, snapshotId, pageRequest);

        // ---- 7. Collect records with minimal fields only ----
        List<DirectoryExportRecord> records = snapshotPage.getContent().stream()
                .map(this::toExportRecord)
                .collect(Collectors.toList());

        // ---- 8. Determine pagination state ----
        boolean hasMore = snapshotPage.hasNext();
        // snapshotComplete is true ONLY on the final page where hasMore is false.
        boolean snapshotComplete = !hasMore;

        // ---- 9. Snapshot boundary (newest source_updated_at on this page) ----
        Instant snapshotBoundary = snapshotPage.getContent().stream()
                .map(SnapshotRecord::getSourceUpdatedAt)
                .filter(java.util.Objects::nonNull)
                .max(Comparator.naturalOrder())
                .orElse(Instant.EPOCH);

        // ---- 10. Persist updated snapshot state after each page ----
        UUID lastSeenUserId = records.isEmpty() ? null : records.get(records.size() - 1).getUserId();
        persistSnapshotState(snapshotId, tenantId, lastSeenUserId, effectivePageSize);

        // ---- 11. Materialized count for this snapshot only ----
        long total = snapshotRecordRepository.countByTenantIdAndSnapshotId(tenantId, snapshotId);

        return DirectoryExportResponse.builder()
                .records(records)
                .snapshotId(snapshotId)
                .snapshotComplete(snapshotComplete)
                .hasMore(hasMore)
                .totalReceived((int) total)
                .totalUnique((int) total)
                .tenantId(tenantId.toString())
                .snapshotBoundary(snapshotBoundary)
                .build();
    }

    private DirectoryExportRecord toExportRecord(SnapshotRecord record) {
        boolean deleted = "deleted".equals(record.getLifecycleStatus());
        boolean active = "active".equals(record.getLifecycleStatus());
        return DirectoryExportRecord.builder()
                .userId(UUID.fromString(record.getSourceUserId()))
                .email(record.getEmail())
                .displayName(record.getDisplayName())
                .roleName(record.getRoleName())
                .isActive(active)
                .deleted(deleted)
                .sourceUpdatedAt(record.getSourceUpdatedAt())
                .snapshotSnapshotAt(record.getSourceUpdatedAt())
                .snapshotId(record.getSnapshotId())
                .build();
    }

    /**
     * Materialize the export records for a tenant when the snapshot starts.
     * One row per user in the tenant at snapshot time, preserving their
     * lifecycle_status and source_updated_at as of that moment.
     */
    private void materializeSnapshotRecords(String snapshotId, UUID tenantId) {
        // Clear any existing materialized records for this snapshot (idempotent).
        // Scoped by tenant as well so a retry can never touch another tenant.
        snapshotRecordRepository.deleteBySnapshotIdAndTenantId(snapshotId, tenantId);

        // Fetch ALL users for this tenant (including inactive and deleted),
        // ordered by id ASC for deterministic ordering.
        List<User> users = userRepository.findByTenantIdOrderByIdAsc(tenantId);

        List<SnapshotRecord> recordsToSave = new ArrayList<>();
        int exportOrder = 0;

        for (User user : users) {
            // Determine lifecycle status based on both isActive and deleted fields
            String lifecycleStatus;
            if (user.isDeleted()) {
                lifecycleStatus = "deleted";
            } else if (user.getIsActive() == null || !user.getIsActive()) {
                lifecycleStatus = "inactive";
            } else {
                lifecycleStatus = "active";
            }
            String roleName = null;
            var userRole = userRoleRepository.findByUserIdAndTenantId(user.getId(), tenantId).orElse(null);
            if (userRole != null && userRole.getRole() != null) {
                roleName = userRole.getRole().getName();
            }
            SnapshotRecord record = SnapshotRecord.builder()
                    .snapshotId(snapshotId)
                    .tenantId(tenantId)
                    .sourceUserId(user.getId().toString())
                    .lifecycleStatus(lifecycleStatus)
                    .email(user.getEmail())
                    .displayName(user.getDisplayName())
                    .roleName(roleName)
                    .sourceUpdatedAt(user.getUpdatedAt() != null ? user.getUpdatedAt() : Instant.EPOCH)
                    .exportOrder(exportOrder++)
                    .build();
            recordsToSave.add(record);
        }

        if (!recordsToSave.isEmpty()) {
            snapshotRecordRepository.saveAll(recordsToSave);
            log.info("Materialized {} export records for snapshot {} tenant {}",
                    recordsToSave.size(), snapshotId, tenantId);
        } else {
            log.warn("No users found for tenant {} during snapshot materialization", tenantId);
        }
    }

    /**
     * Persist the snapshot state for an export invocation in crm_export_job_state.
     * PostgreSQL statement (the CRM database is PostgreSQL): insert or update the
     * single row identified by (snapshot_id, tenant_id).
     */
    private void persistSnapshotState(String snapshotId, UUID tenantId, UUID lastSeenUserId, int pageSize) {
        String sql = "INSERT INTO crm_export_job_state "
                + "(id, snapshot_id, tenant_id, last_seen_user_id, snapshot_boundary, page_size, status, created_at, updated_at) "
                + "VALUES (gen_random_uuid(), ?, CAST(? AS uuid), CAST(? AS uuid), NOW(), ?, 'active', NOW(), NOW()) "
                + "ON CONFLICT (snapshot_id, tenant_id) DO UPDATE SET "
                + "last_seen_user_id = EXCLUDED.last_seen_user_id, "
                + "page_size = EXCLUDED.page_size, "
                + "updated_at = NOW()";

        Query query = entityManager.createNativeQuery(sql);
        query.setParameter(1, snapshotId);
        query.setParameter(2, tenantId.toString());
        query.setParameter(3, lastSeenUserId != null ? lastSeenUserId.toString() : null);
        query.setParameter(4, pageSize);
        query.executeUpdate();
    }

    /**
     * Validate the continuation cursor against the persisted snapshot state.
     * Rejects: unknown snapshot, cross-tenant snapshot, inactive snapshot.
     */
    private void validateCursorAgainstSnapshot(String snapshotId, UUID tenantId) {
        String sql = "SELECT status FROM crm_export_job_state "
                + "WHERE snapshot_id = ? AND tenant_id = CAST(? AS uuid)";
        Query query = entityManager.createNativeQuery(sql);
        query.setParameter(1, snapshotId);
        query.setParameter(2, tenantId.toString());
        List<?> rows = query.getResultList();

        if (rows.isEmpty()) {
            throw new UnauthorizedException("DIRECTORY_SNAPSHOT_INVALID", "Snapshot not found or expired — export may have been reset");
        }

        Object status = rows.get(0);
        if (status == null || !"active".equals(status.toString())) {
            throw new UnauthorizedException("DIRECTORY_SNAPSHOT_INVALID", "Snapshot is no longer active — export may have completed or failed");
        }
    }
}

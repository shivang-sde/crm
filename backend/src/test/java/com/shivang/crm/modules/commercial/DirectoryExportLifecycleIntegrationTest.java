package com.shivang.crm.modules.commercial;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import com.shivang.crm.modules.commercial.dto.DirectoryExportRecord;
import com.shivang.crm.modules.commercial.dto.DirectoryExportResponse;
import com.shivang.crm.modules.commercial.service.CommercialApiKeyService;
import com.shivang.crm.modules.commercial.service.DirectoryExportService;
import com.shivang.crm.shared.exception.UnauthorizedException;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class DirectoryExportLifecycleIntegrationTest {

    @Autowired
    private DirectoryExportService exportService;

    @Autowired
    private CommercialApiKeyService apiKeyService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private UUID tenantId;
    private UUID activeUserId;
    private UUID inactiveUserId;
    private UUID deletedUserId;
    private String rawKey;

    @BeforeEach
    void setUp() {
        tenantId = UUID.randomUUID();
        activeUserId = UUID.randomUUID();
        inactiveUserId = UUID.randomUUID();
        deletedUserId = UUID.randomUUID();

        jdbcTemplate.update(
                "insert into tenants (id, name, slug, is_active, created_at, updated_at) values (?, ?, ?, true, now(), now())",
                tenantId, "Export Test Tenant", "export-test-" + tenantId);

        insertUser(activeUserId, tenantId, "active-" + activeUserId, true, false);
        insertUser(inactiveUserId, tenantId, "inactive-" + inactiveUserId, false, false);
        insertUser(deletedUserId, tenantId, "deleted-" + deletedUserId, false, true);

        rawKey = apiKeyService.generateOrRotate(tenantId, "directory-read").rawKey();
    }

    private void insertUser(UUID id, UUID tenantId, String prefix, boolean active, boolean deleted) {
        jdbcTemplate.update(
                "insert into users (id, tenant_id, email, password_hash, is_active, deleted, deleted_at, created_at, updated_at) "
                        + "values (?, ?, ?, ?, ?, ?, ?, now(), now())",
                id, tenantId, prefix + "@example.com", "not-used", active, deleted,
                deleted ? java.sql.Timestamp.from(java.time.Instant.now()) : null);
    }

    @Test
    void multiPageExportUsesOneSnapshotIdAndDistinguishesLifecycleStates() {
        // Page 0 (size 1) materializes the snapshot.
        DirectoryExportResponse page0 = exportService.exportDirectory(rawKey, "directory-read", null,
                PageRequest.of(0, 1));
        assertThat(page0.getSnapshotId()).isNotBlank();
        assertThat(page0.getHasMore()).isTrue();
        assertThat(page0.getSnapshotComplete()).isFalse();
        assertThat(page0.getRecords()).hasSize(1);

        String snapshotId = page0.getSnapshotId();

        // Page 1 continues with the SAME snapshot id.
        DirectoryExportResponse page1 = exportService.exportDirectory(rawKey, "directory-read", snapshotId,
                PageRequest.of(1, 1));
        assertThat(page1.getSnapshotId()).isEqualTo(snapshotId);
        assertThat(page1.getHasMore()).isTrue();
        assertThat(page1.getSnapshotComplete()).isFalse();

        // Page 2 is the final page.
        DirectoryExportResponse page2 = exportService.exportDirectory(rawKey, "directory-read", snapshotId,
                PageRequest.of(2, 1));
        assertThat(page2.getSnapshotId()).isEqualTo(snapshotId);
        assertThat(page2.getHasMore()).isFalse();
        assertThat(page2.getSnapshotComplete()).isTrue();

        // Collect all records across pages.
        List<DirectoryExportRecord> all = new java.util.ArrayList<>();
        all.addAll(page0.getRecords());
        all.addAll(page1.getRecords());
        all.addAll(page2.getRecords());
        assertThat(all).hasSize(3);

        // Lifecycle states distinguishable.
        long active = all.stream().filter(r -> Boolean.TRUE.equals(r.getIsActive()) && !Boolean.TRUE.equals(r.getDeleted())).count();
        long deleted = all.stream().filter(r -> Boolean.TRUE.equals(r.getDeleted())).count();
        long inactive = all.stream().filter(r -> !Boolean.TRUE.equals(r.getIsActive()) && !Boolean.TRUE.equals(r.getDeleted())).count();
        assertThat(active).isEqualTo(1);
        assertThat(inactive).isEqualTo(1);
        assertThat(deleted).isEqualTo(1);

        // Every record carries the same snapshot id.
        assertThat(all).allMatch(r -> snapshotId.equals(r.getSnapshotId()));
    }

    @Test
    void invalidKeyIsRejected() {
        assertThatThrownBy(() -> exportService.exportDirectory("not-a-real-key", "directory-read", null,
                PageRequest.of(0, 1)))
                .isInstanceOf(UnauthorizedException.class);
    }

    @Test
    void revokedKeyIsRejected() {
        // Rotate creates a new key; the old raw key is now revoked.
        String oldKey = rawKey;
        apiKeyService.generateOrRotate(tenantId, "directory-read");
        assertThatThrownBy(() -> exportService.exportDirectory(oldKey, "directory-read", null,
                PageRequest.of(0, 1)))
                .isInstanceOf(UnauthorizedException.class);
    }

    @Test
    void crossTenantSnapshotIsRejected() {
        UUID otherTenant = UUID.randomUUID();
        jdbcTemplate.update(
                "insert into tenants (id, name, slug, is_active, created_at, updated_at) values (?, ?, ?, true, now(), now())",
                otherTenant, "Other Tenant", "other-" + otherTenant);
        String otherKey = apiKeyService.generateOrRotate(otherTenant, "directory-read").rawKey();

        // Start a snapshot for tenant A.
        DirectoryExportResponse first = exportService.exportDirectory(rawKey, "directory-read", null,
                PageRequest.of(0, 1));
        String snapshotId = first.getSnapshotId();

        // Tenant B cannot continue tenant A's snapshot.
        assertThatThrownBy(() -> exportService.exportDirectory(otherKey, "directory-read", snapshotId,
                PageRequest.of(1, 1)))
                .isInstanceOf(UnauthorizedException.class);
    }
}
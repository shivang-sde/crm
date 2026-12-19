package com.shivang.crm.modules.commercial.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "crm_export_snapshot_records",
    indexes = {
        @Index(name = "idx_snapshot_export_tenant", columnList = "tenant_id"),
        @Index(name = "idx_snapshot_export_order", columnList = "snapshot_id, export_order")
    }
)
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SnapshotRecord {

    @Id
    @GeneratedValue
    @UuidGenerator
    @Column(name = "id", updatable = false, nullable = false)
    private UUID id;

    @Column(name = "snapshot_id", nullable = false)
    private String snapshotId;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "source_user_id", nullable = false, length = 191)
    private String sourceUserId; // the user's id as a string

    @Column(name = "lifecycle_status", nullable = false)
    private String lifecycleStatus; // 'active', 'inactive', or 'deleted'

    @Column(name = "email")
    private String email;

    @Column(name = "display_name")
    private String displayName;

    @Column(name = "role_name")
    private String roleName;

    @Column(name = "source_updated_at", nullable = false)
    private Instant sourceUpdatedAt; // as it existed at snapshot creation

    @Column(name = "export_order", nullable = false)
    private int exportOrder; // deterministic ordering position

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    protected void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = Instant.now();
    }
}
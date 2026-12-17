package com.shivang.crm.modules.meeting.connect;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * One row per processed Connect lifecycle event (Phase 5.4).
 *
 * The primary key is the Connect event id. Inserting it is the idempotency
 * and multi-instance guard: if two CRM instances process the same event, the
 * second insert fails on the key and the status change is skipped. The row
 * is written in the same transaction as the status change and the cursor
 * move, and the Connect acknowledgement happens only after that commit.
 *
 * This table deliberately does not extend BaseEntity: it has no surrogate id
 * and no soft delete.
 */
@Entity
@Table(name = "connect_processed_events")
@Getter
@Setter
@AllArgsConstructor
@NoArgsConstructor
public class ConnectProcessedEvent {

    @Id
    @Column(name = "event_id", nullable = false, length = 64)
    private String eventId;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "meeting_id")
    private UUID meetingId;

    @Column(name = "event_type", nullable = false, length = 64)
    private String eventType;

    /** APPLIED | DUPLICATE | UNMAPPED | UNKNOWN_TYPE */
    @Column(nullable = false, length = 32)
    private String outcome;

    @Column(name = "processed_at", nullable = false)
    private Instant processedAt;

    @PrePersist
    protected void onCreate() {
        if (processedAt == null) {
            processedAt = Instant.now();
        }
    }
}

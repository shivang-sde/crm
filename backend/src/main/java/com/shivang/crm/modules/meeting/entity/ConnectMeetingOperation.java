package com.shivang.crm.modules.meeting.entity;

import java.time.Instant;
import java.util.UUID;

import com.shivang.crm.shared.base.TenantOwnedEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.SuperBuilder;

/**
 * One durable UPDATE or CANCEL intent for a Connect meeting (Phase 5.4-A, V79).
 *
 * The row is written before any HTTP call to Connect. The operation is marked
 * APPLIED only after Connect confirms the result (direct response, or a GET
 * whose state already matches the stored payload). A retry first reads the
 * current Connect state and compares it with the payload snapshot: if Connect
 * already has the intended state, the operation is applied locally with no
 * second write; if Connect has different newer state, the operation becomes
 * FAILED instead of overwriting it. Attempts are bounded; exhaustion leaves
 * the row FAILED for authorized intervention.
 *
 * No credential, guest link or LiveKit token is ever stored here.
 */
@Entity
@Table(name = "connect_meeting_operations")
@Getter
@Setter
@SuperBuilder
@AllArgsConstructor
@NoArgsConstructor
public class ConnectMeetingOperation extends TenantOwnedEntity {

    @Column(name = "meeting_id", nullable = false)
    private UUID meetingId;

    /** Stable CRM-generated id, unique. One id per operation attempt. */
    @Column(name = "operation_ref", nullable = false, length = 191)
    private String operationRef;

    @Enumerated(EnumType.STRING)
    @Column(name = "operation_type", nullable = false, length = 20)
    private OperationType operationType;

    /** Authenticated CRM user who requested the change (the actor). */
    @Column(name = "actor_user_id", nullable = false)
    private UUID actorUserId;

    /** Meeting creator. Sent to Connect as sourceUserId. */
    @Column(name = "creator_user_id", nullable = false)
    private UUID creatorUserId;

    /** Connect version the update was based on (optimistic guard). */
    @Column(name = "expected_version")
    private Integer expectedVersion;

    // Payload snapshot (UPDATE only; null for CANCEL).

    @Column(name = "payload_title", length = 255)
    private String payloadTitle;

    @Column(name = "payload_description", columnDefinition = "TEXT")
    private String payloadDescription;

    @Column(name = "payload_starts_at")
    private Instant payloadStartsAt;

    @Column(name = "payload_duration_min")
    private Integer payloadDurationMin;

    @Column(name = "payload_timezone", length = 64)
    private String payloadTimezone;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private OperationStatus status = OperationStatus.PENDING;

    @Column(nullable = false)
    private int attempts = 0;

    /** Last safe Connect error text. Never holds a credential. */
    @Column(name = "last_error", length = 1024)
    private String lastError;

    @Column(name = "last_attempt_at")
    private Instant lastAttemptAt;

    public enum OperationType {
        UPDATE,
        CANCEL
    }

    public enum OperationStatus {
        PENDING,
        APPLIED,
        FAILED
    }
}

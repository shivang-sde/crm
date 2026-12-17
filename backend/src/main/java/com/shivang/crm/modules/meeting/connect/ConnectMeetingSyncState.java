package com.shivang.crm.modules.meeting.connect;

import com.shivang.crm.shared.base.TenantOwnedEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.SuperBuilder;

/**
 * Per-tenant Connect lifecycle event cursor (Phase 5.4). Delivery in Connect
 * is pull with a monotonic seq, so the cursor is the only delivery state:
 * seq &gt; lastSeq can never skip an event. Acknowledgement in Connect is
 * bookkeeping and does not change what the cursor returns.
 */
@Entity
@Table(name = "connect_meeting_sync_state")
@Getter
@Setter
@SuperBuilder
@AllArgsConstructor
@NoArgsConstructor
public class ConnectMeetingSyncState extends TenantOwnedEntity {

    @Column(name = "last_seq", nullable = false)
    private Long lastSeq = 0L;
}

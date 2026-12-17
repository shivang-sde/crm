package com.shivang.crm.modules.meeting.connect;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.shivang.crm.modules.meeting.connect.ConnectMeetingClient.MeetingEvent;
import com.shivang.crm.modules.meeting.entity.Meeting;
import com.shivang.crm.modules.meeting.entity.Meeting.MeetingStatus;
import com.shivang.crm.modules.meeting.repository.MeetingRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Applies Connect lifecycle events to CRM rows (Phase 5.4).
 *
 * One event per REQUIRES_NEW transaction: insert the processed-event row
 * (primary key = event id, the multi-instance guard), apply the status
 * change, advance the tenant cursor. The poller acknowledges in Connect only
 * after this method returns, i.e. after commit. A failure therefore leaves
 * the cursor behind and the event is delivered again.
 *
 * Unknown types and events whose external ref has no CRM row are recorded
 * and acked, so one bad event cannot block a tenant forever.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ConnectMeetingLifecycleService {

    private final MeetingRepository meetingRepository;
    private final ConnectProcessedEventRepository processedEventRepository;
    private final ConnectMeetingSyncStateRepository syncStateRepository;

    public enum Outcome { APPLIED, DUPLICATE, UNMAPPED, UNKNOWN_TYPE }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Outcome processEvent(UUID tenantId, MeetingEvent event) {
        if (event == null || event.eventId() == null || event.eventId().isBlank()) {
            return Outcome.UNKNOWN_TYPE;
        }
        ConnectMeetingSyncState state = syncState(tenantId);
        if (processedEventRepository.existsById(event.eventId())) {
            advance(state, event.seq());
            syncStateRepository.save(state);
            return Outcome.DUPLICATE;
        }

        Optional<Meeting> found = event.externalMeetingRef() == null
                ? Optional.empty()
                : meetingRepository.findByTenantIdAndConnectExternalRef(tenantId, event.externalMeetingRef());
        if (found.isEmpty()) {
            record(event, tenantId, null, Outcome.UNMAPPED);
            advance(state, event.seq());
            syncStateRepository.save(state);
            return Outcome.UNMAPPED;
        }
        Meeting meeting = found.get();
        Outcome outcome = apply(meeting, event);
        if (outcome == Outcome.UNKNOWN_TYPE) {
            record(event, tenantId, meeting.getId(), outcome);
            advance(state, event.seq());
            syncStateRepository.save(state);
            return outcome;
        }
        record(event, tenantId, meeting.getId(), outcome);
        meetingRepository.save(meeting);
        advance(state, event.seq());
        syncStateRepository.save(state);
        return outcome;
    }

    /** Advance the cursor past an already-processed event (dup after a rollback race). */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void advanceCursorPast(UUID tenantId, Long seq) {
        ConnectMeetingSyncState state = syncState(tenantId);
        advance(state, seq);
        syncStateRepository.save(state);
    }

    @Transactional(readOnly = true)
    public long cursorFor(UUID tenantId) {
        return syncStateRepository.findByTenantIdAndDeletedFalse(tenantId)
                .map(s -> s.getLastSeq() == null ? 0L : s.getLastSeq())
                .orElse(0L);
    }

    private Outcome apply(Meeting meeting, MeetingEvent event) {
        String type = event.type() == null ? "" : event.type();
        String status = event.meetingStatus();
        switch (type) {
            case "meeting.created", "meeting.updated" -> {
                if (status != null && !status.isBlank()) meeting.setConnectStatus(status);
            }
            case "meeting.started" -> meeting.setConnectStatus(
                    status == null || status.isBlank() ? "live" : status);
            case "meeting.ended" -> {
                meeting.setConnectStatus(status == null || status.isBlank() ? "ended" : status);
                if (meeting.getStatus() == MeetingStatus.PLANNED) {
                    meeting.setStatus(MeetingStatus.HELD);
                }
            }
            case "meeting.cancelled" -> {
                meeting.setConnectStatus(status == null || status.isBlank() ? "cancelled" : status);
                meeting.setStatus(MeetingStatus.CANCELLED);
            }
            default -> {
                return Outcome.UNKNOWN_TYPE;
            }
        }
        if (event.connectMeetingId() != null && meeting.getConnectMeetingId() == null) {
            meeting.setConnectMeetingId(event.connectMeetingId());
        }
        meeting.setLastSyncedAt(Instant.now());
        return Outcome.APPLIED;
    }

    private void record(MeetingEvent event, UUID tenantId, UUID meetingId, Outcome outcome) {
        ConnectProcessedEvent row = new ConnectProcessedEvent();
        row.setEventId(event.eventId());
        row.setTenantId(tenantId);
        row.setMeetingId(meetingId);
        row.setEventType(event.type() == null ? "unknown" : event.type());
        row.setOutcome(outcome.name());
        row.setProcessedAt(Instant.now());
        // flush now: a duplicate key must fail this transaction before ack.
        processedEventRepository.saveAndFlush(row);
    }

    private ConnectMeetingSyncState syncState(UUID tenantId) {
        return syncStateRepository.findByTenantIdAndDeletedFalse(tenantId)
                .orElseGet(() -> ConnectMeetingSyncState.builder()
                        .tenantId(tenantId)
                        .createdBy(tenantId)
                        .ownerId(tenantId)
                        .lastSeq(0L)
                        .build());
    }

    private void advance(ConnectMeetingSyncState state, Long seq) {
        if (seq != null && (state.getLastSeq() == null || seq > state.getLastSeq())) {
            state.setLastSeq(seq);
        }
    }
}

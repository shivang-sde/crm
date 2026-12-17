package com.shivang.crm.modules.meeting.connect;

import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.shivang.crm.modules.meeting.connect.ConnectMeetingClient.ConnectApiException;
import com.shivang.crm.modules.meeting.connect.ConnectMeetingClient.EventsPage;
import com.shivang.crm.modules.meeting.connect.ConnectMeetingClient.MeetingEvent;
import com.shivang.crm.modules.meeting.connect.ConnectMeetingLifecycleService.Outcome;
import com.shivang.crm.modules.meeting.entity.ConnectMeetingOperation;
import com.shivang.crm.modules.meeting.entity.ConnectMeetingOperation.OperationStatus;
import com.shivang.crm.modules.meeting.repository.ConnectMeetingOperationRepository;
import com.shivang.crm.modules.meeting.repository.MeetingRepository;
import com.shivang.crm.shared.exception.BusinessException;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Pulls Connect lifecycle events from the CRM backend only (Phase 5.4).
 *
 * Disabled by default: the bean exists only when
 * connect.meetings.poll.enabled=true, so deploying this code cannot start
 * polling against a half-configured tenant.
 *
 * Per tenant: read the stored cursor, fetch a page, process each event in
 * its own transaction, acknowledge in Connect only after that commit, and
 * stop the tenant batch on the first failure without advancing past it.
 * Acknowledgement failure is logged only: the cursor has already moved, and
 * Connect delivery is driven by the cursor, not by the ack.
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "connect.meetings.poll", name = "enabled", havingValue = "true")
@Slf4j
public class ConnectMeetingPoller {

    private final MeetingRepository meetingRepository;
    private final ConnectMeetingOperationRepository operationRepository;
    private final ConnectMeetingClient client;
    private final ConnectMeetingLifecycleService lifecycleService;
    private final MeetingConnectService meetingConnectService;

    @Value("${connect.meetings.poll.batch-size:50}")
    private int batchSize;

    @Scheduled(fixedDelayString = "${connect.meetings.poll.fixed-delay-ms:60000}")
    public void poll() {
        List<UUID> tenantIds;
        try {
            tenantIds = meetingRepository.findDistinctTenantIdsWithConnectMeetings();
        } catch (Exception ex) {
            log.warn("Connect meeting poll skipped: tenant lookup failed ({})", ex.getClass().getSimpleName());
            return;
        }
        for (UUID tenantId : tenantIds) {
            try {
                meetingConnectService.recoverPendingForTenant(tenantId);
            } catch (Exception ex) {
                log.warn("Connect meeting recovery failed for tenant {} ({})", tenantId, ex.getClass().getSimpleName());
            }
            try {
                recoverPendingOperations(tenantId);
            } catch (Exception ex) {
                log.warn("Connect operation recovery failed for tenant {} ({})", tenantId, ex.getClass().getSimpleName());
            }
            pollTenant(tenantId);
        }
    }

    /** Retry durable UPDATE/CANCEL intents left pending by a crash, timeout or restart. */
    private void recoverPendingOperations(UUID tenantId) {
        List<ConnectMeetingOperation> pending;
        try {
            pending = operationRepository.findByTenantIdAndStatusAndDeletedFalseOrderByCreatedAtAsc(
                    tenantId, OperationStatus.PENDING);
        } catch (Exception ex) {
            log.warn("Pending operation lookup failed for tenant {}", tenantId);
            return;
        }
        for (ConnectMeetingOperation op : pending) {
            try {
                meetingConnectService.executeOperation(op, tenantId);
            } catch (Exception ex) {
                log.warn("Pending operation {} failed for tenant {} ({})",
                        op.getOperationRef(), tenantId, ex.getClass().getSimpleName());
            }
        }
    }

    private void pollTenant(UUID tenantId) {
        int limit = Math.max(1, Math.min(100, batchSize));
        long cursor = lifecycleService.cursorFor(tenantId);
        boolean hasMore = true;
        int guard = 0;
        while (hasMore && guard++ < 20) {
            EventsPage page;
            try {
                page = client.listEvents(tenantId, cursor, limit);
            } catch (BusinessException ex) {
                log.warn("Connect event poll failed for tenant {} code {}",
                        tenantId, ex instanceof ConnectApiException c ? c.getConnectCode() : ex.getErrorCode());
                return;
            }
            if (page == null || page.events() == null || page.events().isEmpty()) {
                return;
            }
            for (MeetingEvent event : page.events()) {
                Outcome outcome;
                try {
                    outcome = lifecycleService.processEvent(tenantId, event);
                } catch (DataIntegrityViolationException dup) {
                    // Another instance won the processed-event insert.
                    lifecycleService.advanceCursorPast(tenantId, event.seq());
                    outcome = Outcome.DUPLICATE;
                } catch (Exception ex) {
                    // Stop this tenant batch. Cursor stays behind the failed
                    // event, so Connect delivers it again next run.
                    log.warn("Connect event processing failed tenant {} event {} ({})",
                            tenantId, event.eventId(), ex.getClass().getSimpleName());
                    return;
                }
                try {
                    client.acknowledgeEvent(tenantId, event.eventId());
                } catch (Exception ex) {
                    log.warn("Connect event ack failed tenant {} event {} outcome {}",
                            tenantId, event.eventId(), outcome);
                }
                if (event.seq() != null && event.seq() > cursor) {
                    cursor = event.seq();
                }
            }
            hasMore = Boolean.TRUE.equals(page.hasMore());
            if (page.nextCursor() != null && page.nextCursor() > cursor) {
                cursor = page.nextCursor();
            }
        }
    }
}

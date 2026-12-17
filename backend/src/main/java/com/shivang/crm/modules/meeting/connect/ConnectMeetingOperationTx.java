package com.shivang.crm.modules.meeting.connect;

import java.time.Instant;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.shivang.crm.modules.meeting.entity.ConnectMeetingOperation;
import com.shivang.crm.modules.meeting.entity.ConnectMeetingOperation.OperationStatus;
import com.shivang.crm.modules.meeting.entity.ConnectMeetingOperation.OperationType;
import com.shivang.crm.modules.meeting.entity.Meeting;
import com.shivang.crm.modules.meeting.entity.Meeting.IntegrationStatus;
import com.shivang.crm.modules.meeting.entity.Meeting.MeetingStatus;
import com.shivang.crm.modules.meeting.repository.ConnectMeetingOperationRepository;
import com.shivang.crm.modules.meeting.repository.MeetingRepository;

import lombok.RequiredArgsConstructor;

/**
 * Transaction boundary for the durable Connect operation ledger (Phase 5.4-A).
 *
 * Kept in its own bean so every method runs through the Spring proxy with
 * REQUIRES_NEW. Self-invocation inside MeetingConnectService would not start
 * a new transaction, which is exactly how a cancel intent (or its failure
 * state) could be lost on rollback. Each method here commits on its own:
 * the intent before any HTTP call, and each attempt outcome right after it.
 * HTTP itself is never called inside these transactions.
 */
@Component
@RequiredArgsConstructor
public class ConnectMeetingOperationTx {

    private final ConnectMeetingOperationRepository operationRepository;
    private final MeetingRepository meetingRepository;

    /** Reuse the pending row for (meeting, type) or insert a new intent. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ConnectMeetingOperation recordIntent(ConnectMeetingOperation op) {
        return operationRepository
                .findByTenantIdAndMeetingIdAndOperationTypeAndStatusAndDeletedFalse(
                        op.getTenantId(), op.getMeetingId(), op.getOperationType(), OperationStatus.PENDING)
                .orElseGet(() -> operationRepository.save(op));
    }

    /** Count one attempt and persist it before the HTTP call. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ConnectMeetingOperation beginAttempt(UUID operationId) {
        ConnectMeetingOperation op = operationRepository.getReferenceById(operationId);
        op.setAttempts(op.getAttempts() + 1);
        op.setLastAttemptAt(Instant.now());
        return operationRepository.save(op);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ConnectMeetingOperation markAppliedAndSyncMeeting(UUID operationId, Meeting synced) {
        ConnectMeetingOperation op = operationRepository.getReferenceById(operationId);
        op.setStatus(OperationStatus.APPLIED);
        op.setLastError(null);
        operationRepository.save(op);
        meetingRepository.save(synced);
        return op;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markRetryableFailure(UUID operationId, UUID meetingId, String error, boolean exhausted) {
        ConnectMeetingOperation op = operationRepository.getReferenceById(operationId);
        op.setLastError(clip(error));
        op.setStatus(exhausted ? OperationStatus.FAILED : OperationStatus.PENDING);
        operationRepository.save(op);
        meetingRepository.findById(meetingId).ifPresent(meeting -> {
            meeting.setIntegrationStatus(IntegrationStatus.SYNC_FAILED);
            meeting.setIntegrationError(clip(error));
            meetingRepository.save(meeting);
        });
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markCancelEnded(UUID operationId, Meeting meeting) {
        ConnectMeetingOperation op = operationRepository.getReferenceById(operationId);
        op.setStatus(OperationStatus.APPLIED);
        op.setLastError(null);
        operationRepository.save(op);
        meeting.setConnectStatus("ended");
        meeting.setStatus(MeetingStatus.HELD);
        meeting.setIntegrationStatus(IntegrationStatus.SYNCED);
        meeting.setIntegrationError(null);
        meeting.setLastSyncedAt(Instant.now());
        meetingRepository.save(meeting);
    }

    static String clip(String value) {
        if (value == null) return null;
        return value.length() > 1024 ? value.substring(0, 1024) : value;
    }
}

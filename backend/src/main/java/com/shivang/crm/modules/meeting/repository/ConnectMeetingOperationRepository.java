package com.shivang.crm.modules.meeting.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.shivang.crm.modules.meeting.entity.ConnectMeetingOperation;
import com.shivang.crm.modules.meeting.entity.ConnectMeetingOperation.OperationStatus;
import com.shivang.crm.modules.meeting.entity.ConnectMeetingOperation.OperationType;

@Repository
public interface ConnectMeetingOperationRepository extends JpaRepository<ConnectMeetingOperation, UUID> {

    Optional<ConnectMeetingOperation> findByTenantIdAndMeetingIdAndOperationTypeAndStatusAndDeletedFalse(
            UUID tenantId, UUID meetingId, OperationType operationType, OperationStatus status);

    Optional<ConnectMeetingOperation> findByTenantIdAndOperationRefAndDeletedFalse(UUID tenantId, String operationRef);

    List<ConnectMeetingOperation> findByTenantIdAndStatusAndDeletedFalseOrderByCreatedAtAsc(
            UUID tenantId, OperationStatus status);
}

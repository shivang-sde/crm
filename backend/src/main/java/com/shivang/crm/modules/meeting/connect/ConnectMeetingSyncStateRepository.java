package com.shivang.crm.modules.meeting.connect;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ConnectMeetingSyncStateRepository extends JpaRepository<ConnectMeetingSyncState, UUID> {

    Optional<ConnectMeetingSyncState> findByTenantIdAndDeletedFalse(UUID tenantId);
}

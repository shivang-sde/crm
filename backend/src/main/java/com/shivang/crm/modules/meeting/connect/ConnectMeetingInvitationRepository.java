package com.shivang.crm.modules.meeting.connect;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ConnectMeetingInvitationRepository extends JpaRepository<ConnectMeetingInvitation, UUID> {

    List<ConnectMeetingInvitation> findByTenantIdAndMeetingIdAndDeletedFalseOrderByCreatedAtDesc(
            UUID tenantId, UUID meetingId);

    Optional<ConnectMeetingInvitation> findByTenantIdAndMeetingIdAndExternalInvitationRefAndDeletedFalse(
            UUID tenantId, UUID meetingId, String externalInvitationRef);
}

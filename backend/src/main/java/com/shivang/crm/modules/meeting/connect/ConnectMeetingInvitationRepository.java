package com.shivang.crm.modules.meeting.connect;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface ConnectMeetingInvitationRepository extends JpaRepository<ConnectMeetingInvitation, UUID> {

    @Query("SELECT i FROM ConnectMeetingInvitation i WHERE i.tenantId = :tenantId AND i.meetingId = :meetingId AND i.deleted = false ORDER BY i.createdAt DESC, i.id DESC")
    List<ConnectMeetingInvitation> findByTenantIdAndMeetingIdAndDeletedFalseOrderByCreatedAtDesc(
            @Param("tenantId") UUID tenantId, @Param("meetingId") UUID meetingId);

    Optional<ConnectMeetingInvitation> findByTenantIdAndMeetingIdAndExternalInvitationRefAndDeletedFalse(
            UUID tenantId, UUID meetingId, String externalInvitationRef);
}

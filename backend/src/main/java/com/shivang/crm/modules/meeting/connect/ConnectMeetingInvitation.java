package com.shivang.crm.modules.meeting.connect;

import java.util.UUID;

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
 * CRM bookkeeping for one invitation created through the Connect service API
 * (Phase 5.4). Connect owns admission; this row only remembers what was asked
 * for so the CRM UI can show status and revoke it.
 *
 * The guest join URL is stored because an authorized CRM user must be able to
 * see it again. It is returned only to users holding meeting:invite and is
 * never logged. An email here is a delivery address, never an identity.
 */
@Entity
@Table(name = "connect_meeting_invitations")
@Getter
@Setter
@SuperBuilder
@AllArgsConstructor
@NoArgsConstructor
public class ConnectMeetingInvitation extends TenantOwnedEntity {

    @Column(name = "meeting_id", nullable = false)
    private UUID meetingId;

    @Column(name = "external_invitation_ref", nullable = false, length = 191)
    private String externalInvitationRef;

    /** guest | internal, as sent to Connect. */
    @Column(name = "participant_kind", nullable = false, length = 20)
    private String participantKind;

    @Column(name = "participant_source_user_id", length = 191)
    private String participantSourceUserId;

    @Column(length = 255)
    private String email;

    @Column(length = 150)
    private String name;

    /** active | revoked */
    @Column(nullable = false, length = 20)
    private String status = "active";

    @Column(name = "connect_invitation_id", length = 64)
    private String connectInvitationId;

    @Column(name = "guest_join_url", length = 2048)
    private String guestJoinUrl;
}

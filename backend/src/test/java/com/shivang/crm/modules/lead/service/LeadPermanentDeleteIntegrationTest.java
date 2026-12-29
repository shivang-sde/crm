package com.shivang.crm.modules.lead.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import com.shivang.crm.modules.rbac.service.PermissionEvaluatorService;
import com.shivang.crm.modules.rbac.service.RecordScopeGuard;
import com.shivang.crm.shared.exception.BusinessException;

import jakarta.persistence.EntityManager;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class LeadPermanentDeleteIntegrationTest {

    @MockitoBean
    private RecordScopeGuard recordScopeGuard;

    @MockitoBean
    private PermissionEvaluatorService permissionEvaluatorService;

    @Autowired
    private LeadService leadService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager entityManager;

    private UUID tenantId;
    private UUID userId;

    @BeforeEach
    void setUp() {
        tenantId = UUID.randomUUID();
        userId = UUID.randomUUID();

        jdbcTemplate.update(
            "insert into tenants (id, name, slug, created_at, updated_at) values (?, ?, ?, now(), now())",
            tenantId, "Delete Tenant", "delete-tenant-" + tenantId);
        jdbcTemplate.update(
            "insert into users (id, tenant_id, email, password_hash, first_name, created_at, updated_at) "
                + "values (?, ?, ?, ?, ?, now(), now())",
            userId, tenantId, "deleter." + tenantId + "@example.com", "hash", "Deleter");

        when(recordScopeGuard.requireScope(tenantId, userId, "lead", "delete")).thenReturn("ALL");
        when(permissionEvaluatorService.hasPermission(any(), any(), anyString(), anyString())).thenReturn(true);
    }

    @Test
    void permanentDeleteRemovesLeadAndDetachesRelatedRecords() {
        LeadFixture fixture = createLeadWithDependents();

        leadService.permanentDeleteLead(fixture.leadId(), tenantId, userId);
        entityManager.flush();
        entityManager.clear();

        assertThat(countLeads(fixture.leadId())).isZero();

        // Lead activity history is kept, but no longer points at the deleted lead.
        assertThat(jdbcTemplate.queryForObject(
            "select count(*) from lead_activities where id = ? and lead_id is null",
            Integer.class,
            fixture.leadActivityId())).isEqualTo(1);

        // Deal is kept, but no longer points at the deleted lead.
        assertThat(jdbcTemplate.queryForObject(
            "select count(*) from deals where id = ? and lead_id is null",
            Integer.class,
            fixture.dealId())).isEqualTo(1);

        // Notes use a polymorphic entity reference without a foreign key, so they stay on disk.
        assertThat(jdbcTemplate.queryForObject(
            "select count(*) from entity_notes where id = ?",
            Integer.class,
            fixture.noteId())).isEqualTo(1);

        // Accounts and contacts are preserved.
        assertThat(countAccounts(fixture.accountId())).isEqualTo(1);
        assertThat(countContacts(fixture.contactId())).isEqualTo(1);

        // Generic activity timeline rows are preserved.
        assertThat(jdbcTemplate.queryForObject(
            "select count(*) from activities where id = ?",
            Integer.class,
            fixture.activityId())).isEqualTo(1);
    }

    @Test
    void permanentDeleteWithoutPermissionLeavesLeadAndRelatedRecordsUnchanged() {
        LeadFixture fixture = createLeadWithDependents();
        when(permissionEvaluatorService.hasPermission(any(), any(), anyString(), anyString())).thenReturn(false);

        assertThatThrownBy(() -> leadService.permanentDeleteLead(fixture.leadId(), tenantId, userId))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("Permanent delete permission required");

        entityManager.flush();
        entityManager.clear();

        assertThat(countLeads(fixture.leadId())).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
            "select count(*) from lead_activities where id = ? and lead_id = ?",
            Integer.class,
            fixture.leadActivityId(), fixture.leadId())).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
            "select count(*) from deals where id = ? and lead_id = ?",
            Integer.class,
            fixture.dealId(), fixture.leadId())).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
            "select count(*) from entity_notes where id = ?",
            Integer.class,
            fixture.noteId())).isEqualTo(1);
    }

    private LeadFixture createLeadWithDependents() {
        UUID statusId = UUID.randomUUID();
        jdbcTemplate.update(
            "insert into lead_statuses (id, tenant_id, name, is_default, display_order, created_at, updated_at) "
                + "values (?, ?, 'New', true, 0, now(), now())",
            statusId, tenantId);

        UUID leadId = UUID.randomUUID();
        jdbcTemplate.update(
            "insert into leads (id, tenant_id, first_name, email, status_id, owner_user_id, created_by, created_at, updated_at) "
                + "values (?, ?, 'Jane', ?, ?, ?, ?, now(), now())",
            leadId, tenantId, "jane." + tenantId + "@example.com", statusId, userId, userId);

        UUID leadActivityId = UUID.randomUUID();
        jdbcTemplate.update(
            "insert into lead_activities (id, tenant_id, lead_id, activity_type, description, performed_by, created_at) "
                + "values (?, ?, ?, 'LEAD_CREATED', 'Lead created', ?, now())",
            leadActivityId, tenantId, leadId, userId);

        UUID noteId = UUID.randomUUID();
        jdbcTemplate.update(
            "insert into entity_notes (id, tenant_id, entity_type, entity_id, note, created_by, created_at, updated_at) "
                + "values (?, ?, 'LEAD', ?, 'A note', ?, now(), now())",
            noteId, tenantId, leadId, userId);

        UUID stageId = UUID.randomUUID();
        jdbcTemplate.update(
            "insert into deal_stages (id, tenant_id, name, is_default, display_order, created_at, updated_at) "
                + "values (?, ?, 'Qualification', true, 0, now(), now())",
            stageId, tenantId);

        UUID dealId = UUID.randomUUID();
        jdbcTemplate.update(
            "insert into deals (id, tenant_id, name, stage_id, lead_id, created_by, created_at, updated_at) "
                + "values (?, ?, 'Deal from lead', ?, ?, ?, now(), now())",
            dealId, tenantId, stageId, leadId, userId);

        UUID accountId = UUID.randomUUID();
        jdbcTemplate.update(
            "insert into accounts (id, tenant_id, name, lead_id, created_by, created_at, updated_at) "
                + "values (?, ?, 'Account from lead', ?, ?, now(), now())",
            accountId, tenantId, leadId, userId);

        UUID contactId = UUID.randomUUID();
        jdbcTemplate.update(
            "insert into contacts (id, tenant_id, account_id, first_name, lead_id, created_by, created_at, updated_at) "
                + "values (?, ?, ?, 'Jane', ?, ?, now(), now())",
            contactId, tenantId, accountId, leadId, userId);

        UUID activityId = UUID.randomUUID();
        jdbcTemplate.update(
            "insert into activities (id, tenant_id, entity_type, entity_id, activity_type, performed_by, created_at, updated_at) "
                + "values (?, ?, 'LEAD', ?, 'NOTE_ADDED', ?, now(), now())",
            activityId, tenantId, leadId, userId);

        entityManager.flush();
        entityManager.clear();

        return new LeadFixture(leadId, leadActivityId, noteId, dealId, accountId, contactId, activityId);
    }

    private int countLeads(UUID leadId) {
        Integer count = jdbcTemplate.queryForObject(
            "select count(*) from leads where id = ?", Integer.class, leadId);
        return count == null ? 0 : count;
    }

    private int countAccounts(UUID accountId) {
        Integer count = jdbcTemplate.queryForObject(
            "select count(*) from accounts where id = ?", Integer.class, accountId);
        return count == null ? 0 : count;
    }

    private int countContacts(UUID contactId) {
        Integer count = jdbcTemplate.queryForObject(
            "select count(*) from contacts where id = ?", Integer.class, contactId);
        return count == null ? 0 : count;
    }

    private record LeadFixture(
            UUID leadId,
            UUID leadActivityId,
            UUID noteId,
            UUID dealId,
            UUID accountId,
            UUID contactId,
            UUID activityId) {
    }
}

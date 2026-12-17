-- ============================================================================
-- V76__create_export_snapshot_tables.sql — Point-in-time export snapshot tables
--============================================================================
-- Purpose: Create crm_export_job_state and crm_export_snapshot_records for
--          CRM directory export point-in-time materialization.
--          Additive only; no existing tables or data are modified.
--          CRM-owned: PostgreSQL database only. No cross-database foreign keys
--          to Connect-owned tables.
--============================================================================

-- 1. crm_export_job_state: One row per export invocation, tracking snapshot
--    state, cursor position, and completion status.
CREATE TABLE IF NOT EXISTS crm_export_job_state (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    snapshot_id CHAR(36) NOT NULL,
    tenant_id UUID NOT NULL,
    last_seen_user_id UUID,
    snapshot_boundary TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    page_size INT NOT NULL DEFAULT 500,
    status VARCHAR(20) NOT NULL DEFAULT 'active',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT uq_export_snapshot_tenant UNIQUE (snapshot_id, tenant_id),
    CONSTRAINT fk_export_tenant FOREIGN KEY (tenant_id) REFERENCES tenants (id) ON DELETE CASCADE,
    CONSTRAINT chk_export_status CHECK (status IN ('active', 'completed', 'failed'))
);

-- Indexes for cursor validation and status filtering
CREATE INDEX IF NOT EXISTS idx_export_tenant ON crm_export_job_state (tenant_id);
CREATE INDEX IF NOT EXISTS idx_export_status ON crm_export_job_state (status);
CREATE INDEX IF NOT EXISTS idx_export_snapshot ON crm_export_job_state (snapshot_id);

-- 2. crm_export_snapshot_records: One row per user in a tenant at snapshot time,
--    freezing their lifecycle state for point-in-time export pagination.
--    Bound to exactly one snapshot via snapshot_id and one tenant via tenant_id.
--    No cross-database foreign keys to Connect-owned tables; tenant relationship
--    enforced through application-level validation and the tenant_id FK to tenants.
CREATE TABLE IF NOT EXISTS crm_export_snapshot_records (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    snapshot_id CHAR(36) NOT NULL,
    tenant_id UUID NOT NULL,
    source_user_id VARCHAR(191) NOT NULL,
    lifecycle_status VARCHAR(20) NOT NULL,
    source_updated_at TIMESTAMPTZ NOT NULL,
    export_order INT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT uq_snapshot_user UNIQUE (snapshot_id, tenant_id, source_user_id),
    CONSTRAINT fk_snapshot_tenant FOREIGN KEY (tenant_id) REFERENCES tenants (id) ON DELETE CASCADE
);

-- Indexes for deterministic pagination over materialized records
CREATE INDEX IF NOT EXISTS idx_snapshot_export_tenant ON crm_export_snapshot_records (tenant_id);
CREATE INDEX IF NOT EXISTS idx_snapshot_export_order ON crm_export_snapshot_records (snapshot_id, export_order);

-- Commentary
-- ------------------------------------------------------------------------
-- Design rationale:
--   - Both tables are purely additive; running the migration again is idempotent.
--   - crm_export_job_state uses tenant_id FK to CRM's own `tenants` table (not
--     Connect's `source_tenants`). This is CRM-owned data.
--   - crm_export_snapshot_records is tied to its snapshot by the
--     (snapshot_id, tenant_id) unique key, not by a foreign key: the job-state
--     primary key is a separate row id, and snapshot identity is the
--     snapshot_id value. Tenant is enforced by FK to tenants. No FK to
--     Connect-owned tables.
--   - Tenant relationships are enforced at the DB level via FK, but cross-tenant
--     cursor rejection is also validated application-side in DirectoryExportService.
--   - Export ordering is deterministic: records paginated by export_order ASC.
--   - Snapshot boundary (source_updated_at) is captured at materialization time
--     and stored in crm_export_job_state for consistency checks across pages.
-- ------------------------------------------------------------------------
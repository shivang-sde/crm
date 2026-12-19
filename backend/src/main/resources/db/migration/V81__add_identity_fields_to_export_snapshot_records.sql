-- ============================================================================
-- V81__add_identity_fields_to_export_snapshot_records.sql
-- Additive, forward-only columns for Connect user provisioning.
-- Existing rows keep NULL; no existing data or constraints are changed.
-- ============================================================================

ALTER TABLE crm_export_snapshot_records
    ADD COLUMN IF NOT EXISTS email VARCHAR(255);

ALTER TABLE crm_export_snapshot_records
    ADD COLUMN IF NOT EXISTS display_name VARCHAR(200);

ALTER TABLE crm_export_snapshot_records
    ADD COLUMN IF NOT EXISTS role_name VARCHAR(100);

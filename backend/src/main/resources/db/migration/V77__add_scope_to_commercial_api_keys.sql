-- ============================================================================
-- V77__add_scope_to_commercial_api_keys.sql
--============================================================================
-- Purpose: commercial_integration_api_keys was created in V61 without a
--          `scope` column, while CommercialApiKey maps `scope` as
--          `@Column(nullable = false)`. With spring.jpa.hibernate.ddl-auto=none
--          every read and write of that entity fails against the real schema
--          (missing column on read, NOT NULL violation on write).
--
--          This is a forward-only corrective migration. V61 is already applied
--          and is not modified. Existing rows are backfilled with the scope the
--          directory export credential uses, which is the only scope the current
--          integration code requests.
--============================================================================

ALTER TABLE commercial_integration_api_keys
    ADD COLUMN IF NOT EXISTS scope VARCHAR(64) NOT NULL DEFAULT 'directory-read';

-- Existing credentials predate the column; they were provisioned for the
-- directory export path, so 'directory-read' is their effective scope.
UPDATE commercial_integration_api_keys
   SET scope = 'directory-read'
 WHERE scope IS NULL;

COMMENT ON COLUMN commercial_integration_api_keys.scope IS
    'Credential scope: only directory-read is currently issued by the admin API.';

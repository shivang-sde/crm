-- V84__handle_lead_permanent_delete.sql
-- Ensure permanent delete of leads does not violate foreign-key constraints.
-- Step 1: Drop the existing CASCADE FK on lead_activities and make lead_id nullable.
ALTER TABLE lead_activities DROP CONSTRAINT IF EXISTS fk_lead_activities_lead_id;
ALTER TABLE lead_activities ALTER COLUMN lead_id DROP NOT NULL;
-- Add new FK with ON DELETE SET NULL for lead_activities.
ALTER TABLE lead_activities ADD CONSTRAINT fk_lead_activities_lead_id FOREIGN KEY (lead_id) REFERENCES leads(id) ON DELETE SET NULL;

-- Step 2: Ensure deals.lead_id is nullable (it already is) and add ON DELETE SET NULL constraint if not present.
-- The constraint may already exist; we recreate it with SET NULL.
DO $$
BEGIN
    -- Drop existing constraint if present (name may vary). Use IF EXISTS pattern.
    IF EXISTS (SELECT 1 FROM information_schema.table_constraints WHERE constraint_name = 'fk_deals_lead_id') THEN
        ALTER TABLE deals DROP CONSTRAINT fk_deals_lead_id;
    END IF;
    -- Add new constraint with ON DELETE SET NULL.
    ALTER TABLE deals ADD CONSTRAINT fk_deals_lead_id FOREIGN KEY (lead_id) REFERENCES leads(id) ON DELETE SET NULL;
END $$;

-- Step 3: Optional: clean up any orphan lead references from previous soft deletes (run once).
-- This statement sets lead_id to null in deals where the referenced lead is soft-deleted.
UPDATE deals SET lead_id = NULL WHERE lead_id IN (SELECT id FROM leads WHERE deleted = true);
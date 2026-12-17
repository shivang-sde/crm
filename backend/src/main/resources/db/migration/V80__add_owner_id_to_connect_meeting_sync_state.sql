-- Phase 5.4-B: connect_meeting_sync_state is missing the owner_id column that
-- TenantOwnedEntity maps. V78 created the table without owner_id, so every
-- lifecycle poll failed with "column owner_id does not exist" and no event
-- was ever processed. Nullable: the cursor is tenant-scoped, not user-owned.

ALTER TABLE connect_meeting_sync_state
    ADD COLUMN IF NOT EXISTS owner_id UUID;

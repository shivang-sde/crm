-- Remove lead-level duplicate detection constraints on email/phone.
-- Leads may share email and/or phone numbers; only event-level idempotency is retained.
DROP INDEX IF EXISTS uq_lead_email;
DROP INDEX IF EXISTS uq_lead_phone;
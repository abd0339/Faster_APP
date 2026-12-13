-- Where each one-time code was sent: PHONE (SMS or WhatsApp) or EMAIL.
-- A code sent by email must never prove that a phone number is the user's.
-- Older rows have no value and count as PHONE, which is how they were sent.
--
-- Prod runs ddl-auto=validate, so apply this on the VPS BEFORE deploying the
-- backend that uses it. The running version ignores the extra column.
--
--   docker exec -i faster_postgres psql -U <db-user> -d faster_db \
--       < infra/migrations/0012_otp_channel.sql
--
-- Safe to run multiple times (IF NOT EXISTS).

ALTER TABLE otp_verifications ADD COLUMN IF NOT EXISTS channel VARCHAR(10);

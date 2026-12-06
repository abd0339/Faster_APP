-- cancel_reason: why a store refused an order, shown to the customer.
-- terms_version / terms_accepted_at: which version of the Terms and Privacy
--   Policy a user agreed to when registering, and when.
--
-- Prod runs ddl-auto=validate, so apply this on the VPS BEFORE deploying the
-- backend that uses it. The running version ignores the extra columns.
--
--   docker exec -i faster_postgres psql -U <db-user> -d faster_db \
--       < infra/migrations/0010_cancel_reason_and_terms.sql
--
-- Safe to run multiple times (IF NOT EXISTS).

ALTER TABLE orders ADD COLUMN IF NOT EXISTS cancel_reason VARCHAR(255);
ALTER TABLE users ADD COLUMN IF NOT EXISTS terms_version VARCHAR(20);
ALTER TABLE users ADD COLUMN IF NOT EXISTS terms_accepted_at TIMESTAMP(6) WITHOUT TIME ZONE;

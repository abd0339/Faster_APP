-- password_changed_at: sessions started before it are rejected, so resetting
--   a password signs out whoever else was using the account.
-- item_name: what the store has to prepare, as it was called when ordered.
--
-- Prod runs ddl-auto=validate, so apply this on the VPS BEFORE deploying the
-- backend that uses it. The running version ignores the extra columns.
--
--   docker exec -i faster_postgres psql -U <db-user> -d faster_db \
--       < infra/migrations/0009_password_reset_and_order_items.sql
--
-- Safe to run multiple times (IF NOT EXISTS).

ALTER TABLE users ADD COLUMN IF NOT EXISTS password_changed_at TIMESTAMP(6) WITHOUT TIME ZONE;
ALTER TABLE order_item_lines ADD COLUMN IF NOT EXISTS item_name VARCHAR(255);

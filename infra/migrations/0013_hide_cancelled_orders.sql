-- Lets a customer or a store take a cancelled order off their own list.
-- The order itself is kept: the admin, disputes and the accounts still need it.
--
-- Prod runs ddl-auto=validate, so apply this on the VPS BEFORE deploying the
-- backend that uses it. The running version ignores the extra columns.
--
--   docker exec -i faster_postgres psql -U <db-user> -d faster_db \
--       < infra/migrations/0013_hide_cancelled_orders.sql
--
-- Safe to run multiple times (IF NOT EXISTS).

ALTER TABLE orders ADD COLUMN IF NOT EXISTS hidden_by_customer BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE orders ADD COLUMN IF NOT EXISTS hidden_by_merchant BOOLEAN NOT NULL DEFAULT FALSE;

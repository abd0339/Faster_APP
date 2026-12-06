-- applied_offer_id: the offer an order's price includes, so a cancelled
--   order can give that use back.
-- merchant_commission_billed: whether the order is already in a nightly
--   merchant commission entry, so it is billed exactly once and can be
--   refunded if it is cancelled later.
--
-- Prod runs ddl-auto=validate, so apply this on the VPS BEFORE deploying the
-- backend that uses it. The running version ignores the extra columns.
--
--   docker exec -i faster_postgres psql -U <db-user> -d faster_db \
--       < infra/migrations/0008_add_order_offer_and_billing.sql
--
-- Safe to run multiple times (IF NOT EXISTS).

ALTER TABLE orders ADD COLUMN IF NOT EXISTS applied_offer_id BIGINT;
ALTER TABLE orders ADD COLUMN IF NOT EXISTS merchant_commission_billed BOOLEAN NOT NULL DEFAULT false;

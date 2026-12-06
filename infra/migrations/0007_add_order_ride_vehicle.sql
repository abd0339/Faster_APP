-- Vehicle the customer chose for a ride (MOTO / CAR / TOKTOK). The fare
-- depends on it, so only drivers with that vehicle may take the ride.
-- NULL for deliveries and for rides from app versions that do not send it.
--
-- Prod runs ddl-auto=validate, so apply this on the VPS BEFORE deploying the
-- backend that uses it. The running version ignores the extra column.
--
--   docker exec -i faster_postgres psql -U <db-user> -d faster_db \
--       < infra/migrations/0007_add_order_ride_vehicle.sql
--
-- Safe to run multiple times (IF NOT EXISTS).

ALTER TABLE orders ADD COLUMN IF NOT EXISTS ride_vehicle VARCHAR(20);

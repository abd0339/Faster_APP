-- Profile picture for stores and drivers, shown to customers.
--
-- Prod runs ddl-auto=validate, so apply this on the VPS BEFORE deploying the
-- backend that uses it. The running version ignores the extra column.
--
--   docker exec -i faster_postgres psql -U <db-user> -d faster_db \
--       < infra/migrations/0014_profile_photo.sql
--
-- Safe to run multiple times (IF NOT EXISTS).

ALTER TABLE users ADD COLUMN IF NOT EXISTS photo_url VARCHAR(255);

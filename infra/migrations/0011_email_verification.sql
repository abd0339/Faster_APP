-- Email verification links. Only a SHA-256 hash of the link's token is
-- stored, so a copy of the database cannot be used to verify addresses.
--
-- Prod runs ddl-auto=validate, so apply this on the VPS BEFORE deploying the
-- backend that uses it. The running version ignores the extra columns.
--
--   docker exec -i faster_postgres psql -U <db-user> -d faster_db \
--       < infra/migrations/0011_email_verification.sql
--
-- Safe to run multiple times (IF NOT EXISTS).

ALTER TABLE users ADD COLUMN IF NOT EXISTS email_verify_token_hash VARCHAR(64);
ALTER TABLE users ADD COLUMN IF NOT EXISTS email_verify_sent_at TIMESTAMP(6) WITHOUT TIME ZONE;
CREATE UNIQUE INDEX IF NOT EXISTS ux_users_email_verify_token_hash
    ON users (email_verify_token_hash);

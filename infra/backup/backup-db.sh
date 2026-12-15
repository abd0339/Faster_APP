#!/bin/bash
#
# Faster App — PostgreSQL backup
# ─────────────────────────────────────────────────────
# Runs daily via cron. Dumps the whole database, compresses
# it, verifies the dump is actually readable, and deletes
# backups older than the retention window.
#
# Why verification matters: a backup that was never tested is
# not a backup. A truncated or corrupt dump looks fine on disk
# (right filename, plausible size) and only fails at the moment
# you actually need it. This script refuses to call a backup
# successful unless gzip can read the file back.
#
# Install:
#   mkdir -p /opt/faster-app/scripts /opt/faster-app/backups
#   # copy this file to /opt/faster-app/scripts/backup-db.sh
#   chmod +x /opt/faster-app/scripts/backup-db.sh
#   crontab -e
#   # add:
#   0 3 * * * /opt/faster-app/scripts/backup-db.sh >> /opt/faster-app/backups/backup.log 2>&1
#
set -uo pipefail

# ─── Config ──────────────────────────────────────────
CONTAINER="faster_postgres"
DB_NAME="faster_db"
BACKUP_DIR="/opt/faster-app/backups"
ENV_FILE="/opt/faster-app/.env"
RETENTION_DAYS=30

# The schema currently has 17 tables. A dump with far fewer
# means something went wrong. Raise this as the schema grows.
MIN_TABLES=15

# FIX: this was originally 10 KB, which rejected perfectly valid
# backups — a young database with a schema and modest data
# compresses to ~9 KB. An arbitrary byte threshold is the wrong
# test anyway: it says nothing about whether the dump is USABLE.
# The real check is now content-based (see below); this only
# catches a truly empty file.
MIN_SIZE_BYTES=1024   # 1 KB

TIMESTAMP=$(date +%Y%m%d_%H%M%S)
BACKUP_FILE="$BACKUP_DIR/faster_db_$TIMESTAMP.sql.gz"

log() {
    echo "[$(date '+%Y-%m-%d %H:%M:%S')] $*"
}

log "───────────────────────────────────────"
log "Starting backup"

# ─── Read DB_USERNAME from the same .env the app uses ─
# Avoids hardcoding the username in two places, where they
# would eventually drift apart.
if [ ! -f "$ENV_FILE" ]; then
    log "ERROR: $ENV_FILE not found — cannot read DB credentials"
    exit 1
fi

DB_USER=$(grep -E '^DB_USERNAME=' "$ENV_FILE" | cut -d= -f2- | tr -d '"'"'"' \r')

if [ -z "$DB_USER" ]; then
    log "ERROR: DB_USERNAME not set in $ENV_FILE"
    exit 1
fi

mkdir -p "$BACKUP_DIR"

# ─── Is the database actually up? ────────────────────
if ! docker exec "$CONTAINER" pg_isready -U "$DB_USER" -d "$DB_NAME" >/dev/null 2>&1; then
    log "ERROR: $CONTAINER is not accepting connections — backup aborted"
    exit 1
fi

# ─── Dump ────────────────────────────────────────────
# PIPESTATUS is checked because in a pipeline, $? reports gzip's
# exit code, not pg_dump's. Without this a failed dump piped into
# a successful gzip would look like success.
# --clean --if-exists makes the dump drop each object before
# recreating it, so it can be restored over an existing database
# without the "already exists" failures that silently leave the
# old data in place. Older dumps lack this, which is why
# restore-db.sh also clears the schema itself.
docker exec "$CONTAINER" pg_dump -U "$DB_USER" --clean --if-exists "$DB_NAME" | gzip > "$BACKUP_FILE"
DUMP_STATUS=${PIPESTATUS[0]}

if [ "$DUMP_STATUS" -ne 0 ]; then
    log "ERROR: pg_dump failed (exit $DUMP_STATUS)"
    rm -f "$BACKUP_FILE"
    exit 1
fi

# ─── Verify ──────────────────────────────────────────
if [ ! -f "$BACKUP_FILE" ]; then
    log "ERROR: backup file was not created"
    exit 1
fi

SIZE=$(stat -c%s "$BACKUP_FILE" 2>/dev/null || echo 0)

if [ "$SIZE" -lt "$MIN_SIZE_BYTES" ]; then
    log "ERROR: backup is only ${SIZE} bytes — suspiciously small, treating as failed"
    rm -f "$BACKUP_FILE"
    exit 1
fi

# Can gzip actually read it back? Catches truncation from a
# disk filling up mid-write.
if ! gzip -t "$BACKUP_FILE" 2>/dev/null; then
    log "ERROR: backup is corrupt (gzip integrity check failed)"
    rm -f "$BACKUP_FILE"
    exit 1
fi

# ─── Content verification ────────────────────────────
# The important check: does this dump actually contain a
# database? Size tells you nothing — a dump can be the right
# size and still be an error message, a partial write, or a
# schema with no tables. These three markers together mean the
# file is genuinely restorable.
# Read the header into a variable first: with pipefail, head closing the
# pipe early made gunzip "fail" and every good backup was thrown away.
HEADER=$(gunzip -c "$BACKUP_FILE" 2>/dev/null | head -5 || true)
if ! grep -q "PostgreSQL database dump" <<< "$HEADER"; then
    log "ERROR: file is not a PostgreSQL dump — treating as failed"
    rm -f "$BACKUP_FILE"
    exit 1
fi

TABLE_COUNT=$(gunzip -c "$BACKUP_FILE" | grep -c "CREATE TABLE" || true)
if [ "$TABLE_COUNT" -lt "$MIN_TABLES" ]; then
    log "ERROR: dump has only $TABLE_COUNT tables (expected >= $MIN_TABLES) — treating as failed"
    rm -f "$BACKUP_FILE"
    exit 1
fi

# pg_dump writes this as the last line of a complete dump. If
# it's missing, the dump was cut short.
if ! gunzip -c "$BACKUP_FILE" | tail -5 | grep -q "PostgreSQL database dump complete"; then
    log "ERROR: dump is incomplete (missing end marker) — treating as failed"
    rm -f "$BACKUP_FILE"
    exit 1
fi

SIZE_MB=$(echo "scale=2; $SIZE/1048576" | bc 2>/dev/null || echo "?")
log "OK: $BACKUP_FILE (${SIZE_MB} MB, $TABLE_COUNT tables, verified restorable)"

# ─── Retention ───────────────────────────────────────
# Only runs AFTER a verified-good backup, so a run of failures
# can never quietly delete the last known-good copy.
DELETED=$(find "$BACKUP_DIR" -name "faster_db_*.sql.gz" -mtime +$RETENTION_DAYS -print -delete | wc -l)
if [ "$DELETED" -gt 0 ]; then
    log "Removed $DELETED backup(s) older than $RETENTION_DAYS days"
fi

TOTAL=$(find "$BACKUP_DIR" -name "faster_db_*.sql.gz" | wc -l)
DISK=$(du -sh "$BACKUP_DIR" 2>/dev/null | cut -f1)
log "Retained: $TOTAL backups, $DISK total"
log "Done"
exit 0

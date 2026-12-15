#!/bin/bash
#
# Faster App — PostgreSQL restore
# ─────────────────────────────────────────────────────
# Restores the database from a backup created by backup-db.sh.
#
# This exists so that restoring is a known, tested procedure
# rather than something improvised under pressure at 3am. If
# you have never run this successfully, you do not actually
# know whether your backups work.
#
# Usage:
#   /opt/faster-app/scripts/restore-db.sh /opt/faster-app/backups/faster_db_20260904_030000.sql.gz
#
# WARNING: this REPLACES the current database. Everything
# currently in it is destroyed. A safety dump is taken first.
#
set -uo pipefail

CONTAINER="faster_postgres"
DB_NAME="faster_db"
ENV_FILE="/opt/faster-app/.env"
BACKUP_DIR="/opt/faster-app/backups"

BACKUP_FILE="${1:-}"

if [ -z "$BACKUP_FILE" ]; then
    echo "Usage: $0 <backup-file.sql.gz>"
    echo ""
    echo "Available backups (newest first):"
    ls -lht "$BACKUP_DIR"/faster_db_*.sql.gz 2>/dev/null | head -20 || echo "  none found"
    exit 1
fi

if [ ! -f "$BACKUP_FILE" ]; then
    echo "ERROR: $BACKUP_FILE not found"
    exit 1
fi

# Refuse to restore something that isn't readable — better to
# fail here than halfway through overwriting the live database.
if ! gzip -t "$BACKUP_FILE" 2>/dev/null; then
    echo "ERROR: $BACKUP_FILE is corrupt — refusing to restore from it"
    exit 1
fi

DB_USER=$(grep -E '^DB_USERNAME=' "$ENV_FILE" | cut -d= -f2- | tr -d '"'"'"' \r')
if [ -z "$DB_USER" ]; then
    echo "ERROR: DB_USERNAME not set in $ENV_FILE"
    exit 1
fi

echo "═══════════════════════════════════════════════"
echo "  RESTORE — this REPLACES the live database"
echo "═══════════════════════════════════════════════"
echo "  From: $BACKUP_FILE"
echo "  Into: $DB_NAME on $CONTAINER"
echo ""
echo "  Every order, user and ledger entry currently in"
echo "  the database will be destroyed and replaced."
echo ""
read -p "Type RESTORE to continue: " CONFIRM

if [ "$CONFIRM" != "RESTORE" ]; then
    echo "Cancelled."
    exit 0
fi

# ─── Safety dump of the CURRENT state ────────────────
# If the restore turns out to be the wrong file, or the backup
# is older than expected, this is the only way back.
SAFETY="$BACKUP_DIR/pre_restore_$(date +%Y%m%d_%H%M%S).sql.gz"
echo ""
echo "Taking a safety dump of the current database first..."
docker exec "$CONTAINER" pg_dump -U "$DB_USER" "$DB_NAME" | gzip > "$SAFETY"
if [ "${PIPESTATUS[0]}" -ne 0 ]; then
    echo "ERROR: could not dump the current database — aborting."
    echo "Restoring now would destroy data with no way back."
    rm -f "$SAFETY"
    exit 1
fi
echo "Safety dump: $SAFETY"

# ─── Stop the backend so nothing writes mid-restore ──
echo ""
echo "Stopping backend..."
docker stop faster_backend >/dev/null 2>&1 || true

# ─── Wipe the existing schema first ──────────────────
# CRITICAL: pg_dump's plain format contains no DROP statements.
# Restoring it into a database that still has its tables fails on
# every single object ("relation already exists", "duplicate key")
# and leaves the ORIGINAL data in place — while psql still exits 0,
# so the restore looks like it worked when nothing happened.
#
# Dropping the schema first is what makes a restore actually
# restore. The safety dump above is taken before this point, so
# there is still a way back if the backup turns out to be bad.
echo "Clearing existing schema..."
docker exec -i "$CONTAINER" psql -U "$DB_USER" -d "$DB_NAME" \
    -v ON_ERROR_STOP=1 \
    -c "DROP SCHEMA public CASCADE; CREATE SCHEMA public;" >/dev/null 2>&1

if [ $? -ne 0 ]; then
    echo "ERROR: could not clear the schema — aborting."
    echo "Your data is untouched. Safety dump: $SAFETY"
    docker start faster_backend >/dev/null 2>&1 || true
    exit 1
fi

# ─── Restore ─────────────────────────────────────────
# ON_ERROR_STOP=1 makes psql abort AND exit non-zero on the first
# SQL error. Without it psql prints errors, carries on, and exits
# 0 — which is exactly how a completely failed restore can report
# success.
echo "Restoring..."
gunzip -c "$BACKUP_FILE" | docker exec -i "$CONTAINER" \
    psql -U "$DB_USER" -d "$DB_NAME" -v ON_ERROR_STOP=1 -q >/dev/null
RESTORE_STATUS=${PIPESTATUS[1]}

echo "Starting backend..."
docker start faster_backend >/dev/null 2>&1 || true

if [ "$RESTORE_STATUS" -ne 0 ]; then
    echo ""
    echo "ERROR: restore failed (exit $RESTORE_STATUS)"
    echo ""
    echo "The schema was already cleared, so the database may now be"
    echo "EMPTY or partial. Restore the safety dump to get back:"
    echo "  $0 $SAFETY"
    exit 1
fi

echo ""
echo "✅ Restore complete."
echo "   Previous state saved at: $SAFETY"
echo ""
echo "Verify before trusting it:"
echo "  curl https://faster-app.org/api/health"
echo "  docker exec -it $CONTAINER psql -U $DB_USER -d $DB_NAME -c 'SELECT COUNT(*) FROM users;'"
exit 0

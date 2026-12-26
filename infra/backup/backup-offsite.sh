#!/bin/bash
#
# Faster App: encrypted copy of the nightly backup to Google Drive.
#
# Runs after backup-db.sh. Packs the newest database backup with the uploaded
# files (store images, driver documents), encrypts the package with the
# public key in backup-recipient.txt and uploads it with rclone (remote
# "gdrive"). The private key is NOT on the server: it is kept offline by the
# owner, so a copy of the server or of the Drive folder cannot be read.
# Any failure is emailed to the support mailbox. That needs this script to run:
# with BACKUP_PING_URL in .env it also calls a watching service after every good
# copy, and that service writes when the call does not come.
#
# Install on the server:
#   apt-get install -y rclone age
#   cp infra/backup/backup-offsite.sh /opt/faster-app/scripts/ && chmod +x ...
#   crontab: 30 3 * * * /opt/faster-app/scripts/backup-offsite.sh >> /opt/faster-app/backups/offsite.log 2>&1
#
# Restore: see infra/backup/RESTORE.md
set -uo pipefail

ROOT=${ROOT:-/opt/faster-app}
BACKUP_DIR=$ROOT/backups
RECIPIENT=$ROOT/scripts/backup-recipient.txt
ENV_FILE=$ROOT/.env
REMOTE=gdrive:Faster-backups
KEEP_DAYS=60
VOLUMES="infra_uploads_data infra_private_uploads_data"
ALERT_TO=support@faster-app.org

log() { echo "[$(date '+%Y-%m-%d %H:%M:%S')] $*"; }

# Mails the reason to the support inbox through the same Zoho account the app uses.
alert() {
    local user pass
    user=$(grep -E '^MAIL_USERNAME=' "$ENV_FILE" | cut -d= -f2- | tr -d '"\r')
    pass=$(grep -E '^MAIL_PASSWORD=' "$ENV_FILE" | cut -d= -f2- | tr -d '"\r')
    [ -n "$user" ] && [ -n "$pass" ] || { log "No mailbox configured, alert not sent"; return; }
    # The password goes in a private file, not on the command line, where
    # any process on the server could read it.
    local netrc
    netrc=$(umask 077; mktemp)
    printf 'machine smtp.zoho.com login %s password %s\n' "$user" "$pass" > "$netrc"
    printf 'From: Faster server <%s>\r\nTo: %s\r\nSubject: Faster backup FAILED\r\n\r\nThe off-site backup failed on %s:\r\n\r\n%s\r\n\r\nSee /opt/faster-app/backups/offsite.log on the server.\r\n' \
        "$user" "$ALERT_TO" "$(date '+%Y-%m-%d %H:%M')" "$1" |
        curl -s --max-time 30 --ssl-reqd "smtps://smtp.zoho.com:465" \
            --netrc-file "$netrc" --mail-from "$user" --mail-rcpt "$ALERT_TO" -T - \
        && log "Alert emailed to $ALERT_TO" || log "Could not email the alert"
    rm -f "$netrc"
}

fail() {
    log "ERROR: $1"
    alert "$1"
    exit 1
}

log "───────────────────────────────────────"
log "Starting off-site copy"

[ -s "$RECIPIENT" ] || fail "encryption key $RECIPIENT is missing"

LATEST=$(ls -1t "$BACKUP_DIR"/faster_db_*.sql.gz 2>/dev/null | head -1)
[ -n "$LATEST" ] || fail "no database backup found in $BACKUP_DIR"
AGE_HOURS=$(( ($(date +%s) - $(stat -c %Y "$LATEST")) / 3600 ))
# A stale file means tonight's database backup failed.
[ "$AGE_HOURS" -le 26 ] || fail "newest database backup is $AGE_HOURS hours old: the nightly database backup is failing"

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
STAMP=$(date +%Y%m%d_%H%M%S)
PACKAGE="faster_$STAMP.tar.age"

cp "$LATEST" "$WORK/database.sql.gz" || fail "could not copy $LATEST"
for volume in $VOLUMES; do
    docker run --rm -v "$volume":/data:ro -v "$WORK":/out alpine:3.24 \
        tar -czf "/out/$volume.tar.gz" -C /data . || fail "could not pack the $volume files"
done

tar -cf - -C "$WORK" database.sql.gz $(for v in $VOLUMES; do echo "$v.tar.gz"; done) |
    age -R "$RECIPIENT" -o "$WORK/$PACKAGE" || fail "encryption failed"

rclone copy "$WORK/$PACKAGE" "$REMOTE/" --retries 3 || fail "upload to Google Drive failed"

LOCAL_SIZE=$(stat -c %s "$WORK/$PACKAGE")
REMOTE_SIZE=$(rclone lsf --format s "$REMOTE/$PACKAGE" 2>/dev/null | tr -d '[:space:]')
[ "$LOCAL_SIZE" = "$REMOTE_SIZE" ] || fail "uploaded file has the wrong size ($REMOTE_SIZE of $LOCAL_SIZE bytes)"

rclone delete "$REMOTE" --min-age "${KEEP_DAYS}d" --include "faster_*.tar.age" \
    || log "WARNING: could not remove copies older than $KEEP_DAYS days"

PING=$(grep -E '^BACKUP_PING_URL=' "$ENV_FILE" | cut -d= -f2- | tr -d '"\r')
if [ -n "$PING" ]; then
    curl -fsS --max-time 30 --retry 3 -o /dev/null "$PING" || log "WARNING: could not tell the watching service"
fi

COUNT=$(rclone lsf "$REMOTE" --include "faster_*.tar.age" 2>/dev/null | wc -l)
log "OK: $PACKAGE ($LOCAL_SIZE bytes, from $(basename "$LATEST")), $COUNT copies on Google Drive"
exit 0

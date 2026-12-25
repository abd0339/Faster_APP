# Backups and restore

## What runs every night (server crontab)

| Time | Script | Result |
|------|--------|--------|
| 03:00 | `backup-db.sh` | Database dump in `/opt/faster-app/backups/faster_db_*.sql.gz`, checked to be complete and restorable. Kept 30 days. Log: `backups/backup.log` |
| 03:30 | `backup-offsite.sh` | Newest database dump plus all uploaded files (store images, driver documents), encrypted, copied to Google Drive folder **Faster-backups**. Kept 60 days. Log: `backups/offsite.log`. Any failure is emailed to support@faster-app.org |

Files on Google Drive are encrypted with the public key in `backup-recipient.txt`.
They can only be opened with the private key **`faster-backup-key.txt`**, which is
kept offline by the owner (not on the server, not in this repository). Without that
file the Drive copies cannot be restored, so keep it in more than one safe place.

## Restore after losing the server

1. Set up a new server and the app as usual (Docker, `git clone`, `.env`).
2. Download the newest `faster_YYYYMMDD_HHMMSS.tar.age` from Google Drive → **Faster-backups**.
3. Decrypt it with the private key. Either:
   - on the new server, after `apt-get install -y age`:
     `age -d -i faster-backup-key.txt faster_….tar.age > backup.tar`
   - or on Windows with the official `age` program from
     https://github.com/FiloSottile/age/releases:
     `age.exe -d -i faster-backup-key.txt faster_….tar.age > backup.tar`
4. Unpack: `tar -xf backup.tar` gives
   - `database.sql.gz`: the database
   - `infra_uploads_data.tar.gz`: public uploads (store images)
   - `infra_private_uploads_data.tar.gz`: private uploads (driver documents)
5. Database: copy `database.sql.gz` to `/opt/faster-app/backups/` and run
   `restore-db.sh` with that file name (it asks for confirmation and makes a safety
   dump first).
6. Uploaded files, with the containers stopped:
   ```bash
   docker run --rm -v infra_uploads_data:/data -v "$PWD":/in alpine tar -xzf /in/infra_uploads_data.tar.gz -C /data
   docker run --rm -v infra_private_uploads_data:/data -v "$PWD":/in alpine tar -xzf /in/infra_private_uploads_data.tar.gz -C /data
   ```
7. Road routes: run `bash infra/osrm/update-map.sh` (5 to 10 minutes) and add its
   crontab line. Without it the maps draw straight lines; nothing else changes.
8. Start the app and check `/api/health`, a login, and a store menu with images.

## Setting up the off-site copy again

```bash
apt-get install -y rclone age
cp infra/backup/backup-offsite.sh infra/backup/backup-recipient.txt /opt/faster-app/scripts/
chmod 750 /opt/faster-app/scripts/backup-offsite.sh
# Google Drive remote "gdrive", with the project's own OAuth client
# (Google Cloud project fasterapp-ec0a5, "Faster Backups", Desktop client) and
# scope drive.file:
rclone config create gdrive drive client_id=… client_secret=… scope=drive.file
# crontab:
# 30 3 * * * /opt/faster-app/scripts/backup-offsite.sh >> /opt/faster-app/backups/offsite.log 2>&1
```

The OAuth app must stay **In production**: in Testing mode Google ends the
permission after 7 days and the uploads stop (the failure email will say so).

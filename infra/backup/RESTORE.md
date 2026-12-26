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

## Knowing that the backup still runs

A failed backup sends an email. A server that is off, or a crontab that is gone,
sends nothing. So let somebody outside wait for a sign of life:

1. Make a check at a watching service, for example https://healthchecks.io (free):
   period 1 day, grace time 3 hours, alarm by email.
2. Put its address into `/opt/faster-app/.env`: `BACKUP_PING_URL=https://hc-ping.com/…`
3. Run `/opt/faster-app/scripts/backup-offsite.sh` once. The check must turn green.

From then on you get an email when a night passes without a good copy.

## Keep these four things outside the server

They are in no backup. Without them a new server cannot be the old one:

| What | Where it is | If it is lost |
|------|-------------|---------------|
| `faster-backup-key.txt` | only with the owner | the Google Drive copies cannot be opened |
| `/opt/faster-app/.env` | on the server | make every password and key again (`infra/env.example` lists them) |
| `/opt/faster-app/firebase-service-account.json` | on the server | make a new key in the Firebase console → Project settings → Service accounts |
| The crontab (`crontab -l`) | on the server | see step 9 below |

Keep them in a password manager or on an encrypted USB stick, never in this
repository and never unencrypted in Google Drive.

## Restore after losing the server

About one hour. All commands as root, in this order.

1. **Server**: Debian 13, at least 4 GB of memory, with your SSH key. Point the DNS
   names `faster-app.org` and `www.faster-app.org` to its address.
2. **Programs and code**:
   ```bash
   apt-get update && apt-get install -y git age rclone curl openssl
   curl -fsSL https://get.docker.com | sh
   git clone https://github.com/abd0339/Faster_APP.git /opt/faster-app
   cd /opt/faster-app && bash infra/harden-server.sh
   mkdir -p backups scripts certbot_www frontend/build/web
   ```
3. **Settings**: put `.env` and `firebase-service-account.json` into `/opt/faster-app`,
   then `chmod 600 .env firebase-service-account.json`. The backend is not root and must
   be able to read the key: `chown 100:101 firebase-service-account.json`.
4. **First certificate**. Nginx does not start without one, so it gets a temporary one:
   ```bash
   mkdir -p certbot_data/live/faster-app.org
   openssl req -x509 -newkey rsa:2048 -nodes -days 2 -subj /CN=faster-app.org \
     -keyout certbot_data/live/faster-app.org/privkey.pem \
     -out certbot_data/live/faster-app.org/fullchain.pem
   docker compose -f infra/docker-compose.prod.yml --env-file .env up -d --build
   rm -r certbot_data/live/faster-app.org
   docker run --rm -v /opt/faster-app/certbot_data:/etc/letsencrypt \
     -v /opt/faster-app/certbot_www:/var/www/certbot certbot/certbot certonly \
     --webroot -w /var/www/certbot -d faster-app.org -d www.faster-app.org \
     -m support@faster-app.org --agree-tos --non-interactive
   docker restart faster_nginx
   ```
5. **Newest backup**: download `faster_YYYYMMDD_HHMMSS.tar.age` from Google Drive →
   **Faster-backups**, open it with the private key and unpack it:
   ```bash
   age -d -i faster-backup-key.txt faster_….tar.age > backup.tar && tar -xf backup.tar
   ```
   (On Windows: `age.exe` from https://github.com/FiloSottile/age/releases, same options.)
   It contains `database.sql.gz`, `infra_uploads_data.tar.gz` (store pictures) and
   `infra_private_uploads_data.tar.gz` (driver documents).
6. **Database**: it asks for confirmation first.
   ```bash
   bash infra/backup/restore-db.sh "$PWD/database.sql.gz"
   ```
7. **Uploaded files**:
   ```bash
   docker stop faster_backend
   docker run --rm -v infra_uploads_data:/data -v "$PWD":/in alpine tar -xzf /in/infra_uploads_data.tar.gz -C /data
   docker run --rm -v infra_private_uploads_data:/data -v "$PWD":/in alpine tar -xzf /in/infra_private_uploads_data.tar.gz -C /data
   docker start faster_backend
   rm backup.tar database.sql.gz infra_*uploads_data.tar.gz
   ```
8. **Website**: it comes from GitHub. In the repository settings → Secrets, change
   `VPS_HOST` (and `VPS_SSH_KEY`, if the key is new), then run the last pipeline of
   `main` again.
9. **Nightly jobs**: set up the off-site copy (below), copy the database script with
   `cp infra/backup/backup-db.sh scripts/ && chmod 750 scripts/*.sh`, build the road
   data with `bash infra/osrm/update-map.sh` (5 to 10 minutes; without it the maps draw
   straight lines), and then `crontab -e`:
   ```
   0 3 * * * /opt/faster-app/scripts/backup-db.sh >> /opt/faster-app/backups/backup.log 2>&1
   30 3 * * * /opt/faster-app/scripts/backup-offsite.sh >> /opt/faster-app/backups/offsite.log 2>&1
   30 4 1 * * /opt/faster-app/infra/osrm/update-map.sh >> /opt/faster-app/backups/osrm.log 2>&1
   0 12 * * * docker run --rm -v /opt/faster-app/certbot_data:/etc/letsencrypt -v /opt/faster-app/certbot_www:/var/www/certbot certbot/certbot renew --quiet && docker exec faster_nginx nginx -s reload
   ```
10. **Check**: `https://faster-app.org/api/health` says UP, sign in, open a store with
    pictures, and turn UptimeRobot and the backup check on again.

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

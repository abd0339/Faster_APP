# Deploy and going back

## Deploy

A push to `main` runs all tests and then `infra/deploy.sh` on the server:

1. saves the database (`/opt/faster-app/backups/faster_db_*.sql.gz`)
2. builds the new backend while the old one keeps running
3. starts the new backend; it updates the tables by itself (Flyway)
4. waits until it is healthy, and only then shows the new website

If a step fails, the previous version is put back by itself and the pipeline turns
red. Nothing has to be done by hand, except looking at the reason.

## Settings

All settings are in `/opt/faster-app/.env` on the server. `infra/env.example` lists
every name with its meaning. A change is used after:

```bash
cd /opt/faster-app && docker compose -f infra/docker-compose.prod.yml --env-file .env up -d
```

## Going back later

When a new version is live but wrong, on the server:

```bash
bash /opt/faster-app/infra/deploy.sh rollback
```

This puts the backend and the website of the version before the last deploy back.
It takes about a minute. The next push to `main` deploys the newest version again,
so repair or revert the change on `main` first.

## The database

Going back does not change the database. This is safe because a new version only
adds tables and columns, and an older version ignores them. Keep it that way: remove
or rename a column only one release after the last code that used it.

If the data itself is damaged, put back the dump from before the deploy. Everything
after that moment is lost, so do it only when nothing else helps:

```bash
ls -lt /opt/faster-app/backups/faster_db_*.sql.gz | head
bash /opt/faster-app/infra/backup/restore-db.sh <file>
```

## The first deploy with Flyway

The live database had its tables before Flyway. The first start marks it as version
1 and changes nothing. Compare the tables once before that deploy; the command must
print nothing that matters:

```bash
docker exec faster_postgres pg_dump -U <db-user> -d faster_db --schema-only --no-owner --no-privileges > /tmp/live.sql
```

and compare it with `backend/src/main/resources/db/migration/V1__first_schema.sql`.

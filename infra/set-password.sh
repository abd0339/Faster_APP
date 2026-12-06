#!/bin/bash
# Sets a user's password. Asks for it, so it never ends up in a command line,
# the shell history or a log.
#
#   ssh -t root@<server> bash /opt/faster-app/infra/set-password.sh <phone>
set -euo pipefail

PHONE=$(printf '%s' "${1:-}" | tr -cd '0-9')
CONTAINER=${CONTAINER:-faster_postgres}
DB=${DB:-faster_db}
if [ ${#PHONE} -lt 7 ]; then
  echo "Usage: $0 <phone number>" >&2
  exit 1
fi

DB_USER=$(docker exec "$CONTAINER" printenv POSTGRES_USER)
sql() { docker exec -i "$CONTAINER" psql -v ON_ERROR_STOP=1 -U "$DB_USER" -d "$DB" -qAt; }

MATCH=$(echo "SELECT id || '|' || full_name || '|' || role FROM users WHERE phone LIKE '%$PHONE';" | sql)
if [ -z "$MATCH" ] || [ "$(echo "$MATCH" | wc -l)" -ne 1 ]; then
  echo "Expected exactly one user with that phone number." >&2
  exit 1
fi
IFS='|' read -r ID NAME ROLE <<< "$MATCH"
echo "Changing the password of $NAME ($ROLE)."

read -rsp "New password (at least 12 characters): " PASSWORD; echo
read -rsp "Repeat it: " REPEAT; echo
if [ "$PASSWORD" != "$REPEAT" ]; then echo "They don't match. Nothing changed." >&2; exit 1; fi
if [ ${#PASSWORD} -lt 12 ]; then echo "Too short. Nothing changed." >&2; exit 1; fi
if [ "$(printf '%s' "$PASSWORD" | wc -c)" -gt 72 ]; then echo "Too long. Nothing changed." >&2; exit 1; fi

# Sent over stdin as hex, so no character in it can break out of the SQL.
HEX=$(printf '%s' "$PASSWORD" | od -An -v -tx1 | tr -d ' \n')
sql > /dev/null <<SQL
SET client_min_messages = warning;
SET log_statement = 'none';
SET log_min_error_statement = 'panic';
CREATE EXTENSION IF NOT EXISTS pgcrypto;
UPDATE users
   SET password = crypt(convert_from(decode('$HEX', 'hex'), 'UTF8'), gen_salt('bf', 10)),
       password_changed_at = now() AT TIME ZONE 'UTC'
 WHERE id = $ID;
SQL
echo "Done. Every device is signed out; sign in with the new password."

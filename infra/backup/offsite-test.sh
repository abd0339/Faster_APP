#!/bin/bash
# Tests backup-offsite.sh in a temporary folder, with fake programs.
set -uo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
FAILS=0
check() { if [ "$2" = "$3" ]; then echo "ok    $1"; else echo "WRONG $1: expected '$2', got '$3'"; FAILS=$((FAILS + 1)); fi; }

# rclone keeps the uploaded package; curl writes down what it was asked.
setup() {
    T=$(mktemp -d); export T ROOT=$T/app
    mkdir -p "$T/bin" "$T/drive" "$ROOT/backups" "$ROOT/scripts"
    echo key > "$ROOT/scripts/backup-recipient.txt"
    echo dump > "$ROOT/backups/faster_db_1.sql.gz"
    printf 'MAIL_USERNAME=a\nMAIL_PASSWORD=b\nBACKUP_PING_URL=https://ping.test/abc\n' > "$ROOT/.env"
    cat > "$T/bin/docker" <<'FAKE'
#!/bin/bash
[ -z "${BAD_PACK:-}" ] || exit 1
for word in "$@"; do
  case "$word" in *:/out) out=${word%:/out} ;; /out/*) name=${word#/out/} ;; esac
done
echo files > "$out/$name"
FAKE
    cat > "$T/bin/age" <<'FAKE'
#!/bin/bash
cat > "$4"
FAKE
    cat > "$T/bin/rclone" <<'FAKE'
#!/bin/bash
case "$1 $2" in
  copy*) [ -z "${BAD_UPLOAD:-}" ] || exit 1; cp "$2" "$T/drive/" ;;
  "lsf --format") stat -c %s "$T/drive/"*.age ;;
  lsf*) ls "$T/drive" ;;
esac
FAKE
    cat > "$T/bin/curl" <<'FAKE'
#!/bin/bash
case "$*" in *smtps*) cat > /dev/null; echo mail >> "$T/log" ;; *) echo "${@: -1}" >> "$T/log" ;; esac
[ -z "${BAD_PING:-}" ]
FAKE
    chmod +x "$T/bin/"*
}
run() { PATH="$T/bin:$PATH" bash "$HERE/backup-offsite.sh" > "$T/out" 2>&1; CODE=$?; }
told() { cat "$T/log" 2>/dev/null | tr '\n' ' ' | sed 's/ $//'; }

setup; run
check "a good copy says that it arrived" "0 https://ping.test/abc 1" "$CODE $(told) $(ls "$T/drive" | wc -l | tr -d ' ')"

setup; BAD_UPLOAD=1 run
check "a failed upload sends a mail and says nothing else" "1 mail" "$CODE $(told)"

setup; BAD_PACK=1 run
check "files that cannot be packed: a mail" "1 mail" "$CODE $(told)"

setup; touch -d '2 days ago' "$ROOT/backups/faster_db_1.sql.gz"; run
check "no database backup last night: a mail" "1 mail" "$CODE $(told)"

setup; BAD_PING=1 run
check "the copy counts, even if nobody can be told" "0" "$CODE"

setup; sed -i '/PING/d' "$ROOT/.env"; run
check "without an address nobody is told" "0 " "$CODE $(told)"

exit $((FAILS > 0))

#!/bin/bash
# Tests deploy.sh in a temporary folder, with a real git and a fake docker.
set -uo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
FAILS=0
export GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0=core.autocrlf GIT_CONFIG_VALUE_0=false
check() { if [ "$2" = "$3" ]; then echo "ok    $1"; else echo "WRONG $1: expected '$2', got '$3'"; FAILS=$((FAILS + 1)); fi; }

# The fake docker keeps which version runs and which tag points to what in
# files. BAD_BUILD, BAD_BACKEND and BAD_SITE break every version but $GOOD.
setup() {
    T=$(mktemp -d); export T ROOT=$T/app WAIT=1 SITE_WAIT=1
    mkdir -p "$T/bin" "$T/state" "$T/origin"
    git -C "$T/origin" init -q -b main
    git -C "$T/origin" config user.email t@t; git -C "$T/origin" config user.name t
    mkdir -p "$T/origin/infra/backup"
    echo 'echo backup >> "$T/state/log"; exit ${BAD_BACKUP:-0}' > "$T/origin/infra/backup/backup-db.sh"
    echo old > "$T/origin/version"; printf 'releases/\nfrontend/\n' > "$T/origin/.gitignore"
    git -C "$T/origin" add -A; git -C "$T/origin" commit -qm old
    git clone -q "$T/origin" "$ROOT"
    echo new > "$T/origin/version"; git -C "$T/origin" commit -qam new
    mkdir -p "$ROOT/frontend/build/web" "$ROOT/releases/web-new"
    echo old > "$ROOT/frontend/build/web/index.html"; echo new > "$ROOT/releases/web-new/index.html"
    echo old > "$T/state/running"; echo old > "$T/state/tag-latest"
    cat > "$T/bin/docker" <<'FAKE'
#!/bin/bash
S=$T/state; echo "$*" >> "$S/log"
case "$*" in
  inspect*) cat "$S/running" ;;
  tag*) from=$2; [ -f "$S/tag-${2##*:}" ] && from=$(cat "$S/tag-${2##*:}"); echo "$from" > "$S/tag-${3##*:}" ;;
  *" build backend") [ -z "${BAD_BUILD:-}" ] || exit 1; cat "$ROOT/version" > "$S/tag-latest" ;;
  *" up -d"*) cat "$S/tag-latest" > "$S/running" ;;
  *faster_backend*wget*) [ -z "${BAD_BACKEND:-}" ] || [ "$(cat "$S/running")" = "${GOOD:-old}" ] ;;
  *faster_nginx*curl*) [ -z "${BAD_SITE:-}" ] || [ "$(cat "$S/running")" = "${GOOD:-old}" ] ;;
esac
FAKE
    chmod +x "$T/bin/docker"
}
run() { PATH="$T/bin:$PATH" bash "$HERE/deploy.sh" "$@" > "$T/out" 2>&1; CODE=$?; }
live() { echo "$(cat "$T/state/running") $(cat "$ROOT/frontend/build/web/index.html") $(cat "$ROOT/version")"; }
new() { git -C "$T/origin" rev-parse HEAD; }

setup; run "$(new)"
check "a good version goes live" "0 new new new" "$CODE $(live)"
check "the database is saved first" "backup" "$(head -1 "$T/state/log")"
run rollback
check "rollback brings the old one back" "0 old old old" "$CODE $(live)"

setup; BAD_BUILD=1 run "$(new)"
check "a failed build changes nothing" "1 old old old" "$CODE $(live)"

setup; BAD_BACKEND=1 run "$(new)"
check "a sick backend goes back, the website never changed" "1 old old old" "$CODE $(live)"

setup; BAD_SITE=1 run "$(new)"
check "a broken website goes back" "1 old old old" "$CODE $(live)"

setup; BAD_BACKUP=1 run "$(new)"
check "no backup, no deploy" "1 old old old" "$CODE $(live)"

setup; rm "$ROOT/releases/web-new/index.html"; run "$(new)"
check "no web build, no deploy" "1 old old old" "$CODE $(live)"

# A deploy that failed must not change what "rollback" goes back to.
for bad in BAD_BUILD BAD_BACKEND BAD_SITE; do
    setup; run "$(new)"
    echo newer > "$T/origin/version"; git -C "$T/origin" commit -qam newer
    echo newer > "$ROOT/releases/web-new/index.html"
    export $bad=1 GOOD=new; run "$(new)"; unset $bad GOOD
    check "$bad: the version before stays live" "1 new new new" "$CODE $(live)"
    run rollback
    check "$bad: rollback after it is one version" "0 old old old" "$CODE $(live)"
done

exit $((FAILS > 0))

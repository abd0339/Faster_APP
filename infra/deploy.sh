#!/bin/bash
#
# Faster App: puts one version live, on the server.
#
#   deploy.sh <commit>    used by GitHub Actions, after it sent the web build to
#                         releases/web-new
#   deploy.sh rollback    back to the version before the last deploy
#
# The website changes only after the new backend is healthy. If anything goes
# wrong, the previous version is put back and the script ends with an error.
# The database is never put back by itself: see DEPLOY.md.
set -euo pipefail

ROOT=${ROOT:-/opt/faster-app}
WAIT=${WAIT:-300}          # seconds the backend may need to become healthy
SITE_WAIT=${SITE_WAIT:-30}
RELEASES=$ROOT/releases
WEB=$ROOT/frontend/build/web
IMAGE=infra-backend

compose() {
    docker compose -f "$ROOT/infra/docker-compose.prod.yml" --env-file "$ROOT/.env" "$@"
}

healthy() {
    local end=$((SECONDS + WAIT))
    until docker exec faster_backend wget -qO- http://localhost:8080/api/health >/dev/null 2>&1; do
        [ $SECONDS -lt $end ] || return 1
        sleep 2
    done
}

# nginx.conf is mounted as one file, so a new one is only read after a restart.
site_answers() {
    compose restart nginx || return 1
    local end=$((SECONDS + SITE_WAIT))
    until docker exec faster_nginx curl -fsSk https://localhost/api/health >/dev/null 2>&1; do
        [ $SECONDS -lt $end ] || return 1
        sleep 1
    done
}

# Files are copied into the folder, never the folder itself: nginx has it open.
show_web() {
    mkdir -p "$WEB"
    cp -a "$1/." "$WEB/"
}

go_back() {
    git -C "$ROOT" reset -q --hard "$OLD"
    docker tag $IMAGE:previous $IMAGE:latest
    compose up -d --no-build --remove-orphans || true
    if [ "$1" = with-web ]; then show_web "$RELEASES/web-previous"; fi
    healthy && site_answers
}

failed() {
    echo "FAILED: $1. Putting the previous version back."
    docker logs --tail 40 faster_backend 2>&1 | grep -E "ERROR|Caused by|APPLICATION FAILED" | tail -10 || true
    if go_back "$2"; then
        echo "The previous version is live again."
    else
        echo "THE PREVIOUS VERSION DID NOT START EITHER. Look at: docker logs faster_backend"
    fi
    exit 1
}

if [ "${1:-}" = rollback ]; then
    OLD=$(cat "$RELEASES/previous-commit")
    echo "Going back to $OLD"
    go_back with-web || { echo "The previous version is not healthy"; exit 1; }
    echo "Done. The database was not changed."
    exit 0
fi

NEW=${1:?which commit}
OLD=$(git -C "$ROOT" rev-parse HEAD)
[ -f "$RELEASES/web-new/index.html" ] || { echo "No web build in $RELEASES/web-new"; exit 1; }

echo "── Database backup ──"
bash "$ROOT/infra/backup/backup-db.sh"

echo "── Building $NEW ──"
docker tag "$(docker inspect -f '{{.Image}}' faster_backend)" $IMAGE:previous
git -C "$ROOT" fetch -q origin main
git -C "$ROOT" reset -q --hard "$NEW"
if ! compose build backend; then
    git -C "$ROOT" reset -q --hard "$OLD"
    docker tag $IMAGE:previous $IMAGE:latest
    echo "FAILED: the build. Nothing changed on the live site."
    exit 1
fi

echo "── Starting the backend ──"
compose up -d --remove-orphans || failed "the containers did not start" without-web
healthy || failed "the backend is not healthy after $WAIT seconds" without-web

echo "── Website ──"
rm -rf "$RELEASES/web-previous"
mkdir -p "$RELEASES/web-previous" "$WEB"
cp -a "$WEB/." "$RELEASES/web-previous/"
show_web "$RELEASES/web-new"
site_answers || failed "the website does not answer" with-web

echo "$OLD" > "$RELEASES/previous-commit"
docker image prune -f >/dev/null
echo "Deploy complete: $NEW"

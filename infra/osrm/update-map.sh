#!/bin/bash
#
# Faster App: builds the road network of Lebanon for the OSRM container.
#
# Downloads the newest OpenStreetMap data, builds the network next to the one
# in use, checks it with a real trip, and only then switches to it. If anything
# fails, the running network stays as it is.
#
# Needs about 1.1 GB of free memory and 5 to 10 minutes. It is limited to one
# processor so that the site stays fast.
#
# Install on the server (once by hand, then on the 1st of every month):
#   /opt/faster-app/infra/osrm/update-map.sh
#   crontab: 30 4 1 * * /opt/faster-app/infra/osrm/update-map.sh >> /opt/faster-app/backups/osrm.log 2>&1
set -euo pipefail

ROOT=${OSRM_ROOT:-/opt/faster-app/osrm_data}
IMAGE=ghcr.io/project-osrm/osrm-backend:v26.11.0-debian   # same as in docker-compose.prod.yml
SOURCE=https://download.geofabrik.de/asia/lebanon-latest.osm.pbf
CONTAINER=faster_osrm
CHECK=faster_osrm_check

log() { echo "[$(date '+%Y-%m-%d %H:%M:%S')] $*"; }

mkdir -p "$ROOT"
exec 9> "$ROOT/.lock"
flock -n 9 || { log "already running"; exit 1; }

NEW="build-$(date +%Y%m%d-%H%M%S)"
mkdir "$ROOT/$NEW"
cleanup() {
  docker rm -f "$CHECK" > /dev/null 2>&1 || true
  # Only what this run made, and only if it is not in use.
  if [ "$(readlink "$ROOT/current" || true)" != "$NEW" ]; then
    rm -rf "${ROOT:?}/$NEW"
  fi
}
trap cleanup EXIT

free=$(awk '/MemAvailable/ {print int($2 / 1024)}' /proc/meminfo)
if [ "$free" -lt 1500 ]; then
  log "only $free MB of memory free, 1500 needed: not now"
  exit 1
fi

log "downloading"
curl -fsSL --retry 3 -o "$ROOT/$NEW/lebanon.osm.pbf" "$SOURCE"
want=$(curl -fsSL --retry 3 "$SOURCE.md5" | cut -d' ' -f1)
have=$(md5sum "$ROOT/$NEW/lebanon.osm.pbf" | cut -d' ' -f1)
if [ "$want" != "$have" ]; then
  log "the download is damaged"
  exit 1
fi

log "building"
run() {
  docker run --rm --network none --cpus 1 --memory 1300m --memory-swap 1300m \
    -v "$ROOT/$NEW:/data" "$IMAGE" "$@" > "$ROOT/last-build.log" 2>&1 \
    || { log "failed: $1"; tail -5 "$ROOT/last-build.log"; exit 1; }
}
run osrm-extract -t 1 -p /opt/car.lua /data/lebanon.osm.pbf
run osrm-partition -t 1 /data/lebanon.osrm
run osrm-customize -t 1 /data/lebanon.osrm
rm "$ROOT/$NEW/lebanon.osm.pbf"

log "checking a trip from Beirut to Tripoli"
docker rm -f "$CHECK" > /dev/null 2>&1 || true
docker run -d --name "$CHECK" --memory 512m -p 127.0.0.1:5055:5000 \
  -v "$ROOT/$NEW:/data:ro" "$IMAGE" \
  osrm-routed --algorithm mld /data/lebanon.osrm > /dev/null
answer=$(curl -fsS --retry 10 --retry-delay 1 --retry-all-errors \
  "http://127.0.0.1:5055/route/v1/driving/35.5018,33.8938;35.8497,34.4367?overview=false")
# The first distance is the trip's; later ones belong to its two end points.
km=$(echo "$answer" | grep -oE '"distance":[0-9]+' | head -1 | grep -oE '[0-9]+$')
km=$((km / 1000))
if [ "$km" -lt 70 ] || [ "$km" -gt 110 ]; then
  log "wrong answer: $km km"
  exit 1
fi

log "switching ($km km, as expected)"
OLD=$(readlink "$ROOT/current" || true)
ln -sfn "$NEW" "$ROOT/current"
if docker inspect "$CONTAINER" > /dev/null 2>&1; then
  docker restart "$CONTAINER" > /dev/null
fi
# Keep the previous network for a quick way back; drop older ones.
for dir in "$ROOT"/build-*; do
  name=$(basename "$dir")
  [ "$name" = "$NEW" ] || [ "$name" = "$OLD" ] || rm -rf "$dir"
done
log "done"

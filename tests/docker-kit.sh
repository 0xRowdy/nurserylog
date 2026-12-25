#!/bin/sh
# Run against an extracted kit on a disposable Linux Docker host.
set -eu
: "${1:?Pass the extracted kit directory}" "${2:?Pass an unused loopback port}"
kit=$1
port=$2
work=$(mktemp -d)
export CONTAINER_NAME="nl-test-${work##*.}"
origin=https://family.example:9443
cleaned=0
cleanup() {
  [ "$cleaned" = 0 ] || return 0
  cleaned=1
  docker rm -f "$CONTAINER_NAME" >/dev/null 2>&1 || true
  rm -rf "$work"
}
trap cleanup EXIT
trap 'cleanup; exit 129' HUP
trap 'cleanup; exit 130' INT
trap 'cleanup; exit 143' TERM
run() { docker exec "$CONTAINER_NAME" "$@"; }
healthy() {
  for _ in $(seq 1 30); do
    if [ "$(docker inspect -f '{{.State.Health.Status}}' "$CONTAINER_NAME")" = healthy ]; then return; fi
    sleep 1
  done
  docker logs --tail 10 "$CONTAINER_NAME"
  exit 1
}
mkdir -m 700 "$work/backups"
BACKUP_DIR="$work/backups" sh "$kit/install.sh" "$origin" "$work/data" "$port"
test "$(docker inspect -f '{{.HostConfig.ReadonlyRootfs}}' "$CONTAINER_NAME")" = true
run node server/index.ts pair --image > "$work/qr.gif"
test "$(head -c 3 "$work/qr.gif")" = GIF
run node --input-type=module -e '
  import { readFileSync } from "node:fs"
  import assert from "node:assert/strict"
  const { PUBLIC_ORIGIN, DATA_DIR, HOST, PORT } = process.env
  assert.equal(HOST, "127.0.0.1")
  assert.notEqual(process.getuid(), 0)
  const url = "http://" + HOST + ":" + PORT
  const code = readFileSync(DATA_DIR + "/setup-code", "utf8").trim()
  const res = await fetch(url + "/api/nl/setup", {
    method:"POST", headers:{Origin:PUBLIC_ORIGIN,"Content-Type":"application/json"},
    body:JSON.stringify({code, name:"Test", baby:{name:"Robin", birthDate:"2025-01-01", units:"metric"}})
  })
  assert.equal(res.status, 200)
  assert.match(res.headers.get("set-cookie"), /; Secure/)
'
docker restart "$CONTAINER_NAME" >/dev/null
healthy
curl -fsS "http://127.0.0.1:$port/api/status" | grep -q '"setup":false'
backup=$(run node server/backup.ts)
test -n "$backup"
snapshot="$work/backups/$(basename "$backup")"
test -s "$snapshot"
docker rm -f "$CONTAINER_NAME" >/dev/null
RESTORE_FROM="$snapshot" sh "$kit/install.sh" "$origin" "$work/restore" "$port"
curl -fsS "http://127.0.0.1:$port/api/status" | grep -q '"setup":false'
run node server/index.ts recover --image > "$work/qr.gif"
test "$(head -c 3 "$work/qr.gif")" = GIF
printf 'Kit passed setup, restart, snapshot, restore and recovery.\n'

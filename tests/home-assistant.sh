#!/bin/sh
# Exercise the packaged integration in a disposable Home Assistant Core instance.
set -eu
umask 077
cd "$(dirname "$0")/.."
work=$(mktemp -d)
name="obb-ha-$(printf "%s" "${work##*.}" | tr "[:upper:]" "[:lower:]")"
cleaned=0
cleanup() {
  [ "$cleaned" = 0 ] || return 0
  cleaned=1
  docker rm -f "$name" >/dev/null 2>&1 || true
  docker network rm "$name" >/dev/null 2>&1 || true
  docker image rm "$name:local" >/dev/null 2>&1 || true
  rm -rf "$work"
}
trap cleanup EXIT
trap 'cleanup; exit 129' HUP
trap 'cleanup; exit 130' INT
trap 'cleanup; exit 143' TERM
docker build -t "$name:local" .
docker network create --internal "$name"
docker run -d --name "$name" --network "$name" -e HOST=127.0.0.1 --read-only \
  --tmpfs /state/data:mode=0700,uid=1000,gid=1000 "$name:local"
docker cp "$name:/app/dist/OpenBabyBuddy-Home-Assistant.zip" "$work/component.zip"
cp tests/home-assistant.py "$work/"
for i in $(seq 1 20); do
  if docker exec "$name" test -s /state/data/setup-code; then break; fi
  sleep 1
done
docker exec "$name" cat /state/data/setup-code > "$work/setup-code"
docker run --rm --network "container:$name" -v "$work:/test:ro" --entrypoint python \
  "${HA_IMAGE:-ghcr.io/home-assistant/home-assistant:stable}" /test/home-assistant.py

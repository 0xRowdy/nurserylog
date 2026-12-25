#!/bin/sh
# Run from an extracted Linux kit on the actual Docker host.
set -eu
umask 077
fail() { printf '%s\n' "$*" >&2; exit 1; }
[ "$#" = 2 ] || [ "$#" = 3 ] || fail 'Usage: sh install.sh https://your-private-host:9443 /absolute/local/data/path [loopback-port]'
origin=${1%/}
data=$2
port=${3:-9182}
name=${CONTAINER_NAME:-nurserylog}
case "$origin" in https://?*) ;; *) fail 'Use the private HTTPS address both phones open.' ;; esac
case "$data" in /|*,*) fail 'Choose a dedicated folder without a comma.' ;; /*) ;; *) fail 'Use an absolute path on a local disk.' ;; esac
case "$port" in ''|*[!0-9]*) fail 'Choose a numeric loopback port.' ;; esac
[ "$port" -ge 1024 ] && [ "$port" -le 65535 ] || fail 'Choose a loopback port between 1024 and 65535.'
cd "$(dirname "$0")"
[ -f image.tar ] && [ -f architecture ] || fail 'Run this installer from the extracted Docker kit.'
case "$(uname -m)" in
  x86_64|amd64) arch=amd64 ;;
  aarch64|arm64) arch=arm64 ;;
  *) fail 'This kit needs 64-bit Intel/AMD or ARM Linux.' ;;
esac
[ "$(cat architecture)" = "$arch" ] || fail "Use the $arch kit for this host."
docker info >/dev/null || fail 'Start Docker and run with access to the local Docker engine.'
if docker container inspect "$name" >/dev/null 2>&1; then
  fail "Container $name already exists. See README.md for safe updates."
fi
image="nurserylog:kit-$arch"
docker load -i image.tar
uid=${PUID:-1000}
gid=${PGID:-1000}
if [ "$(id -u)" != 0 ]; then uid=$(id -u); gid=$(id -g); fi
[ "$uid" -gt 0 ] && [ "$gid" -gt 0 ] || fail 'Use a non-root numeric user and group.'
if [ ! -e "$data" ]; then
  mkdir -p "$data"
  if [ "$(id -u)" = 0 ]; then chown "$uid:$gid" "$data"; fi
fi
[ -d "$data" ] && [ ! -L "$data" ] || fail 'Choose a local data directory, outside the kit.'
backup=${BACKUP_DIR:-}
if [ -n "$backup" ]; then
  case "$backup" in /|*,*) fail 'Choose a dedicated backup folder without a comma.' ;; /*) ;; *) fail 'BACKUP_DIR must be an absolute path.' ;; esac
  [ "$backup" != "$data" ] || fail 'Keep BACKUP_DIR separate from the live data directory.'
  [ -d "$backup" ] && [ ! -L "$backup" ] || fail 'BACKUP_DIR must be an existing mounted folder.'
fi
# In host mode the server binds directly to loopback, including on older NAS
# engines where published Docker ports may be reachable from the local network.
set -- --network host --user "$uid:$gid" --cap-drop ALL --security-opt no-new-privileges:true \
  --read-only --tmpfs /tmp:noexec,nosuid,nodev,size=32m --mount "type=bind,source=$data,target=/state/data" \
  -e HOST=127.0.0.1 -e "PORT=$port" -e "PUBLIC_ORIGIN=$origin" -e "VAPID_SUBJECT=${VAPID_SUBJECT:-}" \
  -e "BACKUP_TIME=${BACKUP_TIME:-}" -e "BACKUP_RETENTION_DAYS=${BACKUP_RETENTION_DAYS:-}"
if [ -n "$backup" ]; then
  set -- "$@" --mount "type=bind,source=$backup,target=/backups" -e BACKUP_DIR=/backups
fi
# Check the actual container user's access before starting a restarting service.
docker run --rm "$@" "$image" node --input-type=module -e '
  import { accessSync, constants, readdirSync, statSync } from "node:fs"
  import { createServer } from "node:net"
  import { parseBackupConfig } from "./server/backup.ts"
  const { DATA_DIR, PUBLIC_ORIGIN, HOST, PORT, BACKUP_DIR, BACKUP_TIME, BACKUP_RETENTION_DAYS } = process.env
  if (new URL(PUBLIC_ORIGIN).origin !== PUBLIC_ORIGIN) throw Error("Use an HTTPS origin with no path, credentials or default port.")
  parseBackupConfig({ dataDir: DATA_DIR, backupDir: BACKUP_DIR, backupTime: BACKUP_TIME, backupRetentionDays: BACKUP_RETENTION_DAYS })
  const stat = statSync(DATA_DIR)
  if (stat.uid !== process.getuid() || (stat.mode & 0o077)) throw Error("Use an owner-only data folder (mode 700) owned by UID " + process.getuid())
  accessSync(DATA_DIR, constants.R_OK | constants.W_OK | constants.X_OK)
  if (BACKUP_DIR) {
    if (!statSync(BACKUP_DIR).isDirectory()) throw Error("BACKUP_DIR must be a folder.")
    accessSync(BACKUP_DIR, constants.R_OK | constants.W_OK | constants.X_OK)
  }
  const files = readdirSync(DATA_DIR)
  if (files.length && !files.includes("nurserylog.sqlite")) throw Error("Use an empty folder or an existing journal.")
  const server = createServer()
  server.listen(Number(PORT), HOST, () => server.close())
'
if [ -n "${RESTORE_FROM:-}" ]; then
  [ -s "$RESTORE_FROM" ] || fail 'RESTORE_FROM must name a nonempty snapshot file.'
  docker run --rm -i "$@" "$image" node server/backup.ts restore < "$RESTORE_FROM"
fi
docker run --detach --name "$name" --restart unless-stopped "$@" "$image"
seconds=0
until [ "$(docker inspect -f '{{.State.Health.Status}}' "$name")" = healthy ]; do
  [ "$seconds" -lt 45 ] || fail "Startup check timed out. Inspect docker logs --tail 30 $name."
  seconds=$((seconds + 1))
  sleep 1
done
printf 'NurseryLog started on 127.0.0.1:%s. Forward %s to this port over private HTTPS.\n' "$port" "$origin"
if [ -n "${RESTORE_FROM:-}" ]; then
  printf 'To recover the owner account, run in a private terminal: docker exec %s node server/index.ts recover\n' "$name"
else
  printf 'For first setup, run in a private terminal: docker exec %s node server/index.ts pair\n' "$name"
fi

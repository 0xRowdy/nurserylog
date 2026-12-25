# Build with Docker Compose

For the [prebuilt Synology, Unraid and Omarchy kits](hosting.md), use the included installer. The steps here use the source checkout, Docker Engine 28 or newer and current Docker Compose. They preserve the original `journal` named volume. Docker versions before 28 have a [loopback publishing caveat](https://docs.docker.com/engine/network/port-publishing/). The Linux kits bind directly to loopback and do not publish ports.

## Start and pair

From the project root, copy `.env.example` to `.env` if you do not already have one. For local testing leave `PUBLIC_ORIGIN` blank and open [the local app](http://127.0.0.1:9182). For phones, set it to your [private HTTPS address](hosting.md#2-choose-the-private-address), including any nonstandard port. The proxy on the host forwards to `http://127.0.0.1:9182`. Set `BABY_PORT` and change the proxy target if that port is taken.

```dotenv
PUBLIC_ORIGIN=https://baby.example.net:9443
BABY_PORT=9182
```

For optional Web Push contact settings, see [notifications](notifications.md).

```sh
docker compose up --build --detach --wait
docker compose exec app node server/index.ts pair
```

Scan the QR in the installed app under **Set up your family**. Keep the terminal private. A backup code is printed under the QR. The first phone can invite the second caregiver from **Family**. For lost owner access, run `docker compose exec app node server/index.ts recover` and scan within 15 minutes.

The container runs as a non-root user with the live database, photos and credentials under `/state/data`. Keep this volume private on a local encrypted disk. One household needs one app and one volume. Never use `docker compose down --volumes` on your journal.

## Back up and update

After first setup, the server takes a verified nightly snapshot at `03:10` server time (including all feeds and photos, with live credentials stripped) and keeps seven UTC dates. By default snapshots live inside the `journal` volume under `backups/`, which shares the same disk.

To survive drive failure, mount a private folder on a second disk or NAS into `/backups` in `compose.yaml` and configure `.env`:

```dotenv
BACKUP_DIR=/backups
BACKUP_TIME=03:10
BACKUP_RETENTION_DAYS=14
```

Snapshots are staged and integrity-checked locally before being copied atomically into `/backups`, so network mounts stay safe. If the mount goes offline, the run fails visibly under **Family → Backups** instead of silently writing to the container disk. The owner can also trigger **Back up now** or download a verified `.sqlite` snapshot from **Family → Backups**.

To also export a dated copy manually from the host:

```sh
(
  set -eu
  umask 077
  mkdir -p "$HOME/private-backups"
  file=$(docker compose exec -T app node server/backup.ts)
  test -n "$file"
  docker compose cp "app:$file" "$HOME/private-backups/"
)
```

Keep a separate encrypted copy off the server. Before an upgrade, back up and record the project name shown by `docker compose ls`. Update the checkout, then run `docker compose build --pull` followed by `docker compose up --detach --wait`. Keep the same project name and volume.

## Restore or migrate

Pause logging and take a final snapshot. Use a verified snapshot and an unused project name. Replace the example path. The restore command refuses a nonempty volume, checks the database and clears sessions, invitations, shortcut and Home Assistant tokens, push subscriptions and signing keys. The old volume stays intact.

```sh
snapshot="$HOME/private-backups/2026-01-08.sqlite"
restored=nurserylog-restored
test -s "$snapshot" &&
docker compose -p "$restored" build &&
docker compose -p "$restored" run --rm --no-deps -T app node server/backup.ts restore < "$snapshot" &&
docker compose stop app &&
docker compose -p "$restored" up --detach --wait &&
docker compose -p "$restored" exec app node server/index.ts recover
```

On a new host, omit the line stopping the old app and stop it on the original host. Scan the owner QR, verify the journal, invite caregivers, reconnect shortcuts and Home Assistant, and enable notifications again on each phone. Save the new `COMPOSE_PROJECT_NAME` in `.env` for subsequent commands. For rollback, stop the restored project and return to the original project name before starting the original service.

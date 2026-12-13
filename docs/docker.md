# Private hosting with Docker Compose

Use one server with Docker Engine 28 or newer, modern Docker Compose and a local disk. Run these commands from the repository root. Keep one app replica per database. The `journal` volume holds the SQLite database, including photos, sessions and caregiver records. Docker does not encrypt this volume. Protect the host and use disk encryption.

## Start and pair

For a local trial, open [the loopback address](http://127.0.0.1:9182) on the server after startup. For both phones, first set up a private HTTPS reverse proxy on the host that forwards to `http://127.0.0.1:9182`. Forward the original Origin header, disable buffering for `/api/obb/stream` and allow 5 MB request bodies. Restrict access to trusted devices, for example with Tailscale Serve. Avoid public tunnels.

For HTTPS, add your real origin to a local `.env` file. Include a nonstandard port, if any. Omit paths and the trailing slash. The app uses this address to check requests and set secure cookies. For a local trial, leave `PUBLIC_ORIGIN` unset.

```dotenv
PUBLIC_ORIGIN=https://baby.example.net:9443
```

```sh
docker compose up --build --detach --wait
docker compose exec app cat /state/data/setup-code
```

The printed code grants first-owner access. Open your private address and use the code once to set up the family. The server removes the code file after setup. On the other parent’s phone, connect to the same private network, add the app to the Home Screen and use a new caregiver invitation. Pair from the installed app if its browser session is separate.

Set `BABY_PORT` in `.env` to change the host’s loopback port and update the proxy target accordingly. Keep the `127.0.0.1` binding in [compose.yaml](../compose.yaml). The app runs as an unprivileged user and stores all persistent state under `/state/data`.

If the owner loses access after setup, run `docker compose exec app node server/index.ts recover`. Enter the resulting one-use device code within 15 minutes. Keep it private.

## Back up while the app runs

Use the host’s `sqlite3` CLI for the integrity check. This creates a consistent snapshot, including committed changes still in the write-ahead log. Leave enough space for a second copy on the server. Keep backups encrypted and outside the project.

```sh
(
  set -eu
  umask 077
  file="openbabybuddy-$(date -u +%Y%m%dT%H%M%SZ).sqlite"
  docker compose exec -T app node -e '
    process.chdir(process.env.DATA_DIR)
    const db = new (require("node:sqlite").DatabaseSync)("openbabybuddy.sqlite", {readOnly: true})
    db.prepare("VACUUM INTO ?").run(process.argv[1])
    db.close()
  ' "$file"
  docker compose exec -T app cat "/state/data/$file" > "$HOME/$file"
  test -s "$HOME/$file"
  test "$(sqlite3 -readonly "$HOME/$file" 'PRAGMA integrity_check;')" = ok
  docker compose exec -T app rm "/state/data/$file"
  printf 'Verified %s\n' "$HOME/$file"
)
```

Back up before upgrades. Rebuild with `docker compose build --pull`, then run `docker compose up --detach --wait`. Keep the same Compose project name and volume. Avoid `docker compose down --volumes`, which deletes the journal.

## Restore without overwriting the old volume

Use a verified snapshot and an unused project name. Pause logging until the switch is complete. The restore checks for an empty directory, verifies the database and clears old sessions, invitation codes and shortcut tokens in the restored copy. This prevents restored credentials from silently working again. The original volume remains available for rollback.

```sh
snapshot="$HOME/openbabybuddy-REPLACE_WITH_TIMESTAMP.sqlite"
restored=openbabybuddy-restored
test -s "$snapshot" &&
docker compose -p "$restored" build &&
docker compose -p "$restored" run --rm --no-deps -T app node --input-type=module -e '
  import { createWriteStream, readdirSync, renameSync } from "node:fs"
  import { pipeline } from "node:stream/promises"
  import { DatabaseSync } from "node:sqlite"
  process.chdir(process.env.DATA_DIR)
  if (readdirSync(".").length) throw Error("Use an empty volume.")
  await pipeline(process.stdin, createWriteStream("restore.sqlite", {flags: "wx", mode: 0o600}))
  const db = new DatabaseSync("restore.sqlite")
  if (db.prepare("PRAGMA integrity_check").get().integrity_check !== "ok") throw Error("Invalid backup.")
  db.exec("DELETE FROM sessions; DELETE FROM invites; UPDATE members SET shortcut = NULL;")
  db.close()
  renameSync("restore.sqlite", "openbabybuddy.sqlite")
' < "$snapshot" &&
docker compose stop app &&
export COMPOSE_PROJECT_NAME="$restored" &&
docker compose up --detach --wait &&
docker compose exec app node server/index.ts recover
```

Use the owner code, verify the journal, remove old caregiver access, issue fresh invitations and reconnect shortcuts. Keep the new `COMPOSE_PROJECT_NAME` in `.env` for subsequent commands. To switch back, stop the restored project and return to the original project name before starting the original app.

# Native hosting on Omarchy and other Linux systems

The [Docker kit](hosting.md) is the simplest fresh install. For a native installation use Node.js 24.12 or newer at `/usr/bin/node`, npm, systemd user services and Tailscale Serve. Run the steps from the project root. Keep one service per household. The service binds to loopback port 9182. Check for conflicting listeners and Tailscale services first.

```sh
ss -ltpn
tailscale serve status
npm ci
npm run build
install -d -m 700 ~/.local/opt/nurserylog/release ~/.local/share/nurserylog ~/.config/nurserylog
install -d ~/.config/systemd/user
cp -R dist server shared package.json LICENSE ~/.local/opt/nurserylog/release/
install -d ~/.local/opt/nurserylog/release/node_modules
cp -R node_modules/qr node_modules/@block65 node_modules/uint8array-extras ~/.local/opt/nurserylog/release/node_modules/
install -m 644 deploy/*.service deploy/*.timer ~/.config/systemd/user/
```

Choose an unused HTTPS port. The example below uses 9443. Tailscale Serve must be enabled on the tailnet and the service account must be allowed to configure it. Serve forwards to loopback over the private network. Never enable Funnel for the journal.

```sh
name=$(tailscale status --json | node -e 'let s=""; process.stdin.on("data", b=>s+=b).on("end",()=>console.log(JSON.parse(s).Self.DNSName.replace(/[.]$/, "")))')
printf 'PUBLIC_ORIGIN=https://%s:9443\n' "$name" > ~/.config/nurserylog/server.env
systemctl --user daemon-reload
systemctl --user enable --now nurserylog.service nurserylog-backup.timer
tailscale serve --bg --https=9443 http://127.0.0.1:9182
loginctl show-user "$USER" -p Linger
curl -fsS "https://$name:9443/api/status"
```

A host that must run before user login needs lingering enabled for this service account. Check with the machine administrator if it is disabled. The server must remain awake and connected. Limit access with your tailnet policy, and pair every device in the app.

## First use and recovery

In a private terminal, show the setup QR using the same address and data directory as the service. In the installed phone app, choose **Set up your family → Scan QR code**. A manual code appears below the QR. The server removes the setup secret after use.

```sh
cd ~/.local/opt/nurserylog/release
DATA_DIR="$HOME/.local/share/nurserylog" /usr/bin/node --env-file="$HOME/.config/nurserylog/server.env" server/index.ts pair
```

For a lost owner sign-in, generate a one-use recovery QR in a trusted terminal. Choose **Connect this device → Scan QR code** within 15 minutes.

```sh
cd ~/.local/opt/nurserylog/release
DATA_DIR="$HOME/.local/share/nurserylog" /usr/bin/node --env-file="$HOME/.config/nurserylog/server.env" server/index.ts recover
```

## Operations

The database and photos are in `~/.local/share/nurserylog/nurserylog.sqlite`. Application code and data are separate. During an upgrade, take a snapshot first, run `npm ci` and `npm run build`, replace the application files under `release` including all three runtime package directories listed above, and restart only `nurserylog.service`.

```sh
systemctl --user status nurserylog.service
systemctl --user start nurserylog-backup.service
systemctl --user list-timers nurserylog-backup.timer
journalctl --user -u nurserylog.service -n 30
```

The server takes a verified nightly snapshot automatically at `03:10` server time (`BACKUP_TIME`, default `03:10`), keeping seven UTC dates (`BACKUP_RETENTION_DAYS`, default `7`). To keep using `nurserylog-backup.timer` instead of the built-in schedule, add `BACKUP_TIME=off` to `~/.config/nurserylog/server.env`. To write snapshots to a second disk or mounted NAS folder instead of `~/.local/share/nurserylog/backups/`, set `BACKUP_DIR=/mnt/nas/nurserylog` in `~/.config/nurserylog/server.env` (both `nurserylog.service` and `nurserylog-backup.service` read this file). Each snapshot includes entries, photos and caregiver names, including records deleted after that snapshot. It clears sessions, invitations, shortcut and Home Assistant credentials, push subscriptions and signing keys. An integrity check runs locally before each snapshot is copied atomically to its destination. Check status, trigger an immediate backup, or download a copy in **Family → Backups**. Same-disk snapshots do not cover hardware loss.

## Restore a snapshot

Pause logging. Choose a verified snapshot date and replace the example filename. Keep the old directory intact until you have verified the restored log.

```sh
(
  set -eu
  umask 077
  cd "$HOME/.local/share"
  file=2026-01-08.sqlite
  test -f "nurserylog/backups/$file"
  staging=$(mktemp -d "$PWD/nurserylog-restore-XXXXXXXX")
  DATA_DIR="$staging" /usr/bin/node "$HOME/.local/opt/nurserylog/release/server/backup.ts" restore < "nurserylog/backups/$file"
  systemctl --user stop nurserylog-backup.timer nurserylog-backup.service nurserylog.service
  prior="nurserylog.before-restore-$(date -u +%Y%m%dT%H%M%SZ)"
  test ! -e "$prior"
  mv nurserylog "$prior"
  mv "$staging" nurserylog
  systemctl --user start nurserylog.service nurserylog-backup.timer
)
```

Recover the owner session, then issue fresh invites and any necessary shortcut and Home Assistant tokens. Enable notifications again on each phone. Keep the old directory private and remove it once you are satisfied with the restoration.

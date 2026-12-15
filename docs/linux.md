# Native hosting on Omarchy and other Linux systems

The [Docker kit](hosting.md) is the simplest fresh install. For a native installation use Node.js 24.12 or newer at `/usr/bin/node`, npm, systemd user services and Tailscale Serve. Run the steps from the project root. Keep one service per household. The service binds to loopback port 9182. Check for conflicting listeners and Tailscale services first.

```sh
ss -ltpn
tailscale serve status
npm ci
npm run build
install -d -m 700 ~/.local/opt/openbabybuddy/release ~/.local/share/openbabybuddy ~/.config/openbabybuddy
install -d ~/.config/systemd/user
cp -R dist server shared package.json LICENSE ~/.local/opt/openbabybuddy/release/
install -d ~/.local/opt/openbabybuddy/release/node_modules
cp -R node_modules/qr node_modules/@block65 node_modules/uint8array-extras ~/.local/opt/openbabybuddy/release/node_modules/
install -m 644 deploy/*.service deploy/*.timer ~/.config/systemd/user/
```

Choose an unused HTTPS port. The example below uses 9443. Tailscale Serve must be enabled on the tailnet and the service account must be allowed to configure it. Serve forwards to loopback over the private network. Never enable Funnel for the journal.

```sh
name=$(tailscale status --json | node -e 'let s=""; process.stdin.on("data", b=>s+=b).on("end",()=>console.log(JSON.parse(s).Self.DNSName.replace(/[.]$/, "")))')
printf 'PUBLIC_ORIGIN=https://%s:9443\n' "$name" > ~/.config/openbabybuddy/server.env
systemctl --user daemon-reload
systemctl --user enable --now openbabybuddy.service openbabybuddy-backup.timer
tailscale serve --bg --https=9443 http://127.0.0.1:9182
loginctl show-user "$USER" -p Linger
curl -fsS "https://$name:9443/api/status"
```

A host that must run before user login needs lingering enabled for this service account. Check with the machine administrator if it is disabled. The server must remain awake and connected. Limit access with your tailnet policy, and pair every device in the app.

## First use and recovery

In a private terminal, show the setup QR using the same address and data directory as the service. In the installed phone app, choose **Set up your family → Scan QR code**. A manual code appears below the QR. The server removes the setup secret after use.

```sh
cd ~/.local/opt/openbabybuddy/release
DATA_DIR="$HOME/.local/share/openbabybuddy" /usr/bin/node --env-file="$HOME/.config/openbabybuddy/server.env" server/index.ts pair
```

For a lost owner sign-in, generate a one-use recovery QR in a trusted terminal. Choose **Connect this device → Scan QR code** within 15 minutes.

```sh
cd ~/.local/opt/openbabybuddy/release
DATA_DIR="$HOME/.local/share/openbabybuddy" /usr/bin/node --env-file="$HOME/.config/openbabybuddy/server.env" server/index.ts recover
```

## Operations

The database and photos are in `~/.local/share/openbabybuddy/openbabybuddy.sqlite`. Application code and data are separate. During an upgrade, take a snapshot first, run `npm ci` and `npm run build`, replace the application files under `release` including all three runtime package directories listed above, and restart only `openbabybuddy.service`.

```sh
systemctl --user status openbabybuddy.service
systemctl --user start openbabybuddy-backup.service
systemctl --user list-timers openbabybuddy-backup.timer
journalctl --user -u openbabybuddy.service -n 30
```

The backup timer runs daily at 03:10 server time. A successful run after setup keeps the latest seven UTC dates under `~/.local/share/openbabybuddy/backups/`. Each snapshot includes entries, photos and caregiver names, including records deleted after that snapshot. It clears sessions, invitations, shortcut and Home Assistant credentials, push subscriptions and signing keys. An integrity check runs before each snapshot replaces an older copy. The snapshots share the server disk. Use separately protected storage if you need disk-failure recovery.

## Restore a snapshot

Pause logging. Choose a verified snapshot date and replace the example filename. Keep the old directory intact until you have verified the restored log.

```sh
(
  set -eu
  umask 077
  cd "$HOME/.local/share"
  file=2026-01-08.sqlite
  test -f "openbabybuddy/backups/$file"
  staging=$(mktemp -d "$PWD/openbabybuddy-restore-XXXXXXXX")
  DATA_DIR="$staging" /usr/bin/node "$HOME/.local/opt/openbabybuddy/release/server/backup.ts" restore < "openbabybuddy/backups/$file"
  systemctl --user stop openbabybuddy-backup.timer openbabybuddy-backup.service openbabybuddy.service
  prior="openbabybuddy.before-restore-$(date -u +%Y%m%dT%H%M%SZ)"
  test ! -e "$prior"
  mv openbabybuddy "$prior"
  mv "$staging" openbabybuddy
  systemctl --user start openbabybuddy.service openbabybuddy-backup.timer
)
```

Recover the owner session, then issue fresh invites and any necessary shortcut and Home Assistant tokens. Enable notifications again on each phone. Keep the old directory private and remove it once you are satisfied with the restoration.

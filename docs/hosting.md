# Run NurseryLog on your own server

**Use one always-on host for the whole family.** Both phones connect to the same private HTTPS address. The Docker kit contains a prebuilt app and a small installer. It needs Docker Engine on 64-bit Linux, a local disk and a private HTTPS proxy on that host. Installation works offline with no registry login, npm or Compose plugin.

Keep an existing native Linux or Compose install if it works for you. The kits use the same SQLite format. To switch hosts, use the restore instructions below. Two live copies will diverge.

## 1. Pick a host and kit

Run `uname -m` on the host. Use **amd64** for `x86_64` and **arm64** for `aarch64`. The NAS must support Docker. A 32-bit NAS can store encrypted backup copies while another machine runs the app.

| Host | Prepare the host | Suggested private journal directory |
| --- | --- | --- |
| Synology DSM | Install Container Manager in Package Center. Use a Docker-capable model. Copy the kit to a private folder in File Station. Use a trusted SSH terminal for installation. | `/volume1/docker/nurserylog/journal` |
| Unraid | Enable Docker under Settings → Docker. Use the web terminal. Put appdata on a local pool that stays mounted. Replace `cache` with the actual pool name and keep the live directory off the mover schedule. | `/mnt/cache/appdata/nurserylog/journal` |
| Omarchy / Arch Linux | Use the installed Docker engine or install `docker` with pacman. Run `sudo systemctl enable --now docker`. Run as a user with Docker access or use sudo. | `$HOME/.local/share/nurserylog-docker` |

Keep the live journal outside the extracted kit, off SMB/NFS and out of sync folders. Use a private, encrypted disk and restrict share permissions and inherited NAS ACLs. SQLite uses a write-ahead log and needs local locking. Photos are inside the database. The database itself is unencrypted.

## 2. Choose the private address

Install Tailscale on the host and phones and connect them to your tailnet. Find the server’s full DNS name in Tailscale. Use a dedicated host name if other services on the same name are untrusted. Check `tailscale serve status` and choose an unused HTTPS port. Examples below use 9443 for HTTPS and 9182 for the app’s loopback port.

Replace the example address with the exact HTTPS address the phones will use, with no path or trailing slash. The name `PUBLIC_ORIGIN` in the app refers to that browser address. The address can stay entirely private.

## 3. Start the container

Copy the matching archive and checksum to the host. From that folder, run the following commands, replacing `amd64` with `arm64` when needed.

```sh
sha256sum -c NurseryLog-linux-amd64.tar.gz.sha256
tar -xzf NurseryLog-linux-amd64.tar.gz
cd NurseryLog-linux-amd64
```

Use the command for your host. Set the correct address and data path first. A new installation creates its own directory. Keep the same path for updates.

**Synology**

```sh
sudo sh install.sh https://baby.example.net:9443 /volume1/docker/nurserylog/journal
```

**Unraid**

```sh
sh install.sh https://baby.example.net:9443 /mnt/cache/appdata/nurserylog/journal
```

**Omarchy**

```sh
sh install.sh https://baby.example.net:9443 "$HOME/.local/share/nurserylog-docker"
```

Use the same Docker privileges for the commands below. For example, prefix `docker` with `sudo` on Synology if needed. The installer runs the app as the invoking non-root user, or as UID and GID 1000 when invoked as root. To use a dedicated NAS account, run as root with `PUID` and `PGID` set to its numeric IDs. Existing folders must belong to that user, have mode 700 and be empty or contain an existing journal. A permission error calls for checking the directory owner, mode and ACLs. Never make the folder world-writable.

If 9182 is taken, append a free port such as `9190` to the install command and replace 9182 in the proxy commands. The kit uses the Linux host network with the app bound to `127.0.0.1`. It publishes no Docker ports, drops all capabilities and has a read-only root filesystem. Docker restarts the container after a reboot.

## 4. Connect over HTTPS

On the server, check the local app, then configure the free HTTPS port. If a proxy already forwards this address, keep that configuration.

```sh
curl -fsS http://127.0.0.1:9182/api/status
tailscale serve --bg --https=9443 http://127.0.0.1:9182
tailscale serve status
```

Follow Tailscale’s HTTPS prompt if needed. On DSM the CLI may be at `/var/packages/Tailscale/target/bin/tailscale`. Check that the URL printed by Serve matches the one used at installation. Restrict access to your devices with tailnet permissions. Avoid Funnel, router port forwarding and public tunnels.

An existing private HTTPS proxy also works. Forward the root of the site to `http://127.0.0.1:9182`, preserve the original Origin header, allow 5 MB request bodies and disable response buffering on `/api/nl/stream`. Use a read timeout above 20 seconds. With a containerized proxy, remember that its loopback normally points to itself.

## 5. Pair the phones

1. Open the private HTTPS address on each phone. Add it to the Home Screen first if you want an installed app. Launch the new icon so it keeps its own sign-in.
2. In a private terminal on the server, run `docker exec nurserylog node server/index.ts pair`. On the first phone, tap **Set up your family → Scan QR code**, then add your names and preferences. The phone’s regular camera also works for browser pairing.
3. In **Family → Invite caregiver**, show the second parent the new QR. They choose **Connect this device → Scan QR code** and enter their own name. Each invitation expires after 24 hours or one use. **Link my device** signs in as the current caregiver.
4. If scanning fails, choose **Enter a code instead**. The terminal prints a backup code. Family hides it under **Can’t scan? Use a code or link**. Treat QR images and links like passwords. Keep them out of support tickets and shared folders.

If the terminal wraps the QR, widen it or export a private image with `(umask 077; docker exec nurserylog node server/index.ts pair --image > setup-qr.gif)`. Delete it after use. If the owner loses access, run `docker exec nurserylog node server/index.ts recover` and scan within 15 minutes. Recovery leaves other signed-in devices connected.

After pairing, choose **Take a tour** by Quick log or open **Family → App tour**. See [Home Assistant](home-assistant.md) to connect a dashboard and [Notifications](notifications.md) to choose caregiver alerts and reminders. Both are optional. Web Push uses the configured server address as the sender contact by default. To change it, set `VAPID_SUBJECT` to a valid `mailto:` or HTTPS contact URI for the install command and future updates.

## Backups, migration and updates

**Back up.** After setup, the container takes a verified nightly snapshot automatically at `03:10` server time (configurable with `BACKUP_TIME=HH:MM` or `off`, and `BACKUP_RETENTION_DAYS=7`–`365`). Each snapshot includes entries and photos, runs an integrity check, and strips sessions, invitations, shortcut and Home Assistant tokens, push subscriptions and signing keys.

To write nightly snapshots to a second disk, array pool or mounted NAS share instead of the live journal disk, pass `BACKUP_DIR` to `install.sh` (and keep it on updates):

```sh
# Unraid (live journal on cache pool, nightly backups on the array):
BACKUP_DIR=/mnt/user/backups/nurserylog sh install.sh https://baby.example.net:9443 /mnt/cache/appdata/nurserylog/journal

# Synology or Linux (second volume, USB drive, or mounted NAS folder):
sudo BACKUP_DIR=/volume2/private-backups/nurserylog sh install.sh https://baby.example.net:9443 /volume1/docker/nurserylog/journal
```

Snapshots are staged and verified locally before being copied atomically into `BACKUP_DIR`. If the backup mount goes offline, **Family → Backups** reports the failure and lets the owner run **Back up now** or download a verified `.sqlite` copy directly. You can also run `docker exec nurserylog node server/backup.ts` manually at any time. Store an encrypted copy off the server and keep enough free space for a full snapshot.

**Move or restore.** Pause logging, take a final snapshot and stop the old app. Copy the verified snapshot privately to the target. From the extracted kit on that host, choose a new, empty directory. Supply your own paths and address.

```sh
RESTORE_FROM=/private/backup/2026-01-08.sqlite sh install.sh https://baby.example.net:9443 /private/new-journal
docker exec nurserylog node server/index.ts recover
```

When using sudo, put `sudo` before `RESTORE_FROM=...`. On the same host, rename the stopped container first as described below. Restore checks database integrity, clears credentials and refuses to replace an existing journal. Pair the owner, check records and photos, then invite caregivers, reconnect shortcuts and Home Assistant, and enable notifications again on each phone. Keep the old service stopped.

**Update.** Back up first. Save the original address, journal path, user IDs and loopback port. Stop and keep the old container for rollback with `docker stop nurserylog` followed by `docker rename nurserylog nurserylog-previous`. Extract the new kit elsewhere and rerun the original install command with the same settings. Do not set `RESTORE_FROM` for an ordinary update. Verify the journal on both phones before removing the previous container. To roll back, stop and rename the replacement, rename the previous container back and start it. Never run two containers against one journal.

## Troubleshooting

- **Cannot load the app** — check `docker ps`, `docker logs --tail 30 nurserylog`, the local status URL, Tailscale and the HTTPS proxy in that order.
- **Origin mismatch** — use the exact scheme, host and port configured at install. Recreate the container with the right address and the same data directory if it changed.
- **A fresh setup screen after an update** — stop the new container and check the mounted data path before entering any records.
- **Changes appear only after refresh** — check proxy buffering and timeouts for the event stream.

See [Tailscale Serve](https://tailscale.com/docs/features/tailscale-serve), [Tailscale on Synology](https://tailscale.com/docs/integrations/synology) and [Unraid storage](https://docs.unraid.net/unraid-os/using-unraid-to/manage-storage/shares/).

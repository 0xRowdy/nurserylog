<img src="assets/icon.svg" width="72" height="72" alt="">

# NurseryLog

A private, self-hosted newborn care journal for families. Run it on your own server with Node.js and SQLite — no cloud account, no external database, no tracking. Both parents see the last feed, diaper and sleep, log updates in real time, and finish timers started on another phone. Open source under the [MIT license](LICENSE).

**[Try the interactive demo](https://0xrowdy.github.io/nurserylog/)** (runs entirely in your browser)

<p align="center">
  <img src="assets/preview-today.png" alt="NurseryLog Today view with shared newborn feed countdown, last care handoff, and quick log" width="66%" />
  <img src="assets/preview-night.png" alt="NurseryLog mobile night mode" width="31%" />
</p>

<p align="center">
  <img src="assets/preview-trends.png" alt="NurseryLog sleep trends chart and nap estimate" width="84%" />
</p>

## What the family can do

- **Today** shows the last feed, diaper and sleep, running timers, recent entries and daily totals. Quick log supports nursing by side, bottles by milk type and volume, solids, pumping, diaper details, sleep and tummy time.
- **[Newborn mode](docs/notifications.md#newborn-mode)** gives all caregivers one countdown to the next feed. Turn it on in Feed or Family. The first interval is two hours from the feed start. Change the interval or count from the end on any feed. Each phone needs notifications enabled to get the alert.
- **Journal** groups events by day. Search notes, filter by activity or date, see upcoming appointments, view milestone photos and correct past entries. Edits identify the caregiver. An edit made against an outdated entry is rejected so it cannot overwrite someone else’s changes.
- **Trends** charts daily counts, sleep and tummy time, bottle intake and pumped milk over 7, 14 or 30 days. Sleep estimates use recent awake intervals and longer evening sleeps. Wait for a few recorded patterns before expecting a window. Estimates are descriptive and have no clinical status.
- **Growth** plots weight, length and head circumference from your measurements. US and metric display units can be changed without replacing the original measurements.
- **Report** summarizes feeds, diapers, sleep, pumping, growth, visits, vaccines, medicines and temperatures over a date range. Other notes and milestones are optional. Use Print or save PDF to make a copy for a clinician. No automatic sharing.
- **Family** manages invitations, device pairing, profile, units and optional [Siri and Apple Watch shortcuts](docs/shortcuts.md). The watch needs a network path to your private server. Siri and iCloud have their own privacy settings.
- **[Home Assistant](docs/home-assistant.md)** adds a private dashboard device with four care timestamps, three timer indicators, quick logging buttons and an optional bottle preset.
- **[Notifications](docs/notifications.md)** can alert each phone about other caregivers’ updates and optional feed and diaper reminders. Push is off until enabled on that device.

Choose **Take a tour** beside Quick log for a five-step walkthrough on the live screens. Skip it at any point or replay it in **Family → App tour**. To practice without touching the family journal, open the demo and start the tour from Family.

## Native apps

The web app installs to the home screen of any phone. There are also native [iPhone and Android apps](docs/native-apps.md) for the same server, built from this repository: SwiftUI and Jetpack Compose, with no accounts, tracking or push services.

## Quick start

### Local (Node.js 24.12+)

The production backend runs on Node’s built-in HTTP and SQLite modules. There is no external account, hosted database or analytics service.

```sh
npm ci
npm run build
npm start
```

Open [http://127.0.0.1:9182/](http://127.0.0.1:9182/). You can try a demo family first — it lives in memory and never writes to the server. In a second terminal, run `npm run pair` using the same environment as the server. For a local trial on one screen, choose **Enter a code instead** with the backup code under the QR. Set up private HTTPS (such as Tailscale Serve) before pairing phones.

### Docker Compose

```sh
docker compose up -d --build
docker compose exec app node server/index.ts pair
```

See [docs/docker.md](docs/docker.md) for setting `PUBLIC_ORIGIN`, reverse proxy notes, and backups.

### Choose a host

Run only one server per household. Keep the database on local storage and give both phones the same private address.

| If you have… | Use… |
| --- | --- |
| Docker Compose on any Linux/macOS host | [Build from source with a persistent named volume](docs/docker.md) |
| Synology, Unraid or Omarchy with Docker | [Offline Docker kit, pairing and migration](docs/hosting.md) |
| Linux with systemd and Node.js | [Native service with a daily backup timer](docs/linux.md) |

To build an offline Docker kit from this checkout with Docker Buildx (for Synology, Unraid or Omarchy with no registry login or build tools on the target host), run `sh scripts/docker-kit.sh amd64` or `sh scripts/docker-kit.sh arm64`. The script writes an archive and SHA-256 checksum in the project root.

## Use two phones

1. Set `PUBLIC_ORIGIN` to the exact private HTTPS address both phones use, including any nonstandard port. The Docker kit sets this from the address you give the installer.
2. Open the address on both phones. In Safari, choose Share, then View More if necessary, then Add to Home Screen. Keep Open as Web App enabled. In Chrome for Android, choose Add to Home screen and Install.
3. Show the private setup QR using the command in your host guide. Launch **NurseryLog** and choose **Set up your family → Scan QR code**. Enter your name, the baby’s name or nickname, birth date and units. The server discards the setup credential after use.
4. Open **Family → Invite caregiver**. The other parent chooses **Connect this device → Scan QR code** in their installed app, scans your screen and enters their name. Each invite works once within 24 hours. Use **Link my device** only for your own additional devices.

Your phone’s regular camera can also open the link in a browser. An installed app may have a separate sign-in. The in-app scanner reads camera frames and QR images locally. Keep the QR and private link secret. If necessary, open **Can’t scan? Use a code or link** on the inviting phone and **Enter a code instead** on the receiving phone.

The phones need a connection to the server for live sync and saves. A reconnect fetches current data. If a save fails, keep the form open and retry after restoring connectivity. The service worker shows an offline message without caching the journal or photos.

## Privacy and recovery

All paired caregivers can view, edit, print and delete the shared records. The owner can remove a caregiver and change the profile. A session lasts up to one year. Sign out on shared devices. If the owner loses access, run the recovery command in the host guide, or `npm run recover` with the service’s `DATA_DIR` and `PUBLIC_ORIGIN`. Scan the resulting QR within 15 minutes. Recovery leaves existing sessions active.

The SQLite database includes the photos. The app resizes uploaded images and strips camera metadata before upload. Fonts, icons and the interface are served locally. Protect the server and backups with disk encryption and private file permissions. The database itself is not independently encrypted. Keep setup codes, tokens, database files, and exported reports out of source control. Use a dedicated hostname if other services running on the same host name are untrusted.

See the [server reference](server/API.md) for the data directory, endpoint contract, origin checks, network settings and session scope. The server takes verified nightly snapshots (with photos included and live credentials stripped), and supports `BACKUP_DIR` for writing atomically to a mounted second disk or NAS. Check status, run a backup now, or download a `.sqlite` copy in **Family → Backups**, or run `node server/backup.ts` from the server. A same-disk backup does not cover hardware loss.

## Develop and verify

GitHub Actions runs the production build, backend tests, mobile Chromium and WebKit tests, and a Home Assistant integration test on pull requests to `main` and pushes to `main`. The checks use disposable test journals and require no family credentials.

The native apps live in `apps/` with their own [contract](apps/SPEC.md) and checks. See [the native guide](docs/native-apps.md#develop).

Run `npm start` for the backend and `npm run dev` in a separate terminal for the development frontend. Use a temporary `DATA_DIR` for development. Keep `PUBLIC_ORIGIN` unset for local HTTP development.

```sh
npm test
npx playwright install chromium webkit
npm run test:e2e
```

Playwright builds the production frontend and starts a fresh loopback server and temporary database per test. Tests cover QR images, a simulated camera feed, manual pairing, live handoffs, photos, stale edits, revocation, reports, the app tour, Home Assistant setup and notification settings. The browser tests simulate the vendor subscription and stop delivery at the server transport. Full Chromium also injects a local push event into the production worker. Run `sh tests/home-assistant.sh` for a separate check with Home Assistant Core. On an isolated Linux Docker host, run `sh tests/docker-kit.sh ./NurseryLog-linux-amd64 49184` with the extracted kit and an unused port to exercise restart, backup, restore and recovery.

To regenerate the app icons from the original vector, run `node scripts/icons.mjs`. To verify or rebuild the signed shortcut on macOS, see [the shortcut guide](docs/shortcuts.md).

## License

The web app, the server and everything else outside `apps/` use the [MIT license](LICENSE).

The iPhone and Android apps in `apps/` use the [PolyForm Shield license](apps/LICENSE). You can read, change and build them for your own family. You can't use that code to offer a competing app or service, paid or free. Bundled fonts, icons and libraries keep their own licenses.

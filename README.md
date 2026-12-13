<img src="assets/icon.svg" width="72" height="72" alt="">

# OpenBabyBuddy

A mobile web app for one baby and the people who care for them. Run it on your own server. Both parents can see the last feed, diaper and sleep, log an update, or finish a timer started on another device. The backend is MIT licensed.

## What the family can do

- **Today** shows the last feed, diaper and sleep, running timers, recent entries and daily totals. Quick log supports nursing by side, bottles by milk type and volume, solids, pumping, diaper details, sleep and tummy time.
- **Journal** groups events by day. Search notes, filter by activity or date, see upcoming appointments, view milestone photos and correct past entries. Edits identify the caregiver. An edit made against an outdated entry is rejected so it cannot overwrite someone else’s changes.
- **Trends** charts daily counts, sleep and tummy time, bottle intake and pumped milk over 7, 14 or 30 days. Sleep estimates use recent awake intervals and longer evening sleeps. Wait for a few recorded patterns before expecting a window. Estimates are descriptive and have no clinical status.
- **Growth** plots weight, length and head circumference from your measurements. US and metric display units can be changed without replacing the original measurements.
- **Report** summarizes feeds, diapers, sleep, pumping, growth, visits, vaccines, medicines and temperatures over a date range. Other notes and milestones are optional. Use Print or save PDF to make a copy for a clinician. No automatic sharing.
- **Family** manages invitations, device pairing, profile, units and optional [Siri and Apple Watch shortcuts](docs/shortcuts.md). The watch needs a network path to your private server. Siri and iCloud have their own privacy settings.

## Start locally

Use Node.js 24.12 or newer and npm. The production backend runs on Node’s built-in HTTP and SQLite modules. There is no external account, hosted database or analytics service.

```sh
npm ci
npm run build
npm start
```

Open [the local app](http://127.0.0.1:9182/). You can try a demo family first. It lives in memory and never populates the server. For your real family, read the one-time setup code with `cat data/setup-code` on the host. Enter it on the first device together with a caregiver name, a baby name or nickname, a birth date and a unit preference. The server discards the code after setup.

## Use two phones

1. Use [private Linux hosting](docs/linux.md) or [Docker Compose](docs/docker.md). Give the server a private HTTPS address reachable by both phones. Set `PUBLIC_ORIGIN` to that exact origin, including the port. Keep the app behind your private network.
2. Open the address on both phones. In Safari, choose Share, then View More if necessary, then Add to Home Screen. Keep Open as Web App enabled. In Chrome for Android, choose Add to Home screen and Install.
3. Launch **Baby Buddy** from the first phone’s home screen. Set up the family there. Open **Family → Invite caregiver** and give the resulting one-time code to the other parent.
4. On the other phone, open the new icon and choose **Connect this device**. Enter the invitation code and their name. Each invite works for 24 hours or until used once. Use **Link my device** only for your own additional devices.

The phones need a connection to the server for live sync and saves. A reconnect fetches current data. If a save fails, keep the form open and retry after restoring connectivity. The service worker shows an offline message without caching the journal or photos.

## Privacy and recovery

All paired caregivers can view, edit, print and delete the shared records. The owner can remove a caregiver and change the profile. A session lasts up to one year. Sign out on shared devices. If the owner loses access, run `npm run recover` on the server with the same `DATA_DIR`. Use the resulting device code within 15 minutes. Recovery does not revoke other sessions.

The SQLite database includes the photos. The app resizes uploaded images and strips camera metadata before upload. Fonts, icons and the interface are served locally. Protect the server and backups with disk encryption and private file permissions. The database itself is not independently encrypted. Keep setup codes, tokens, database files, and exported reports out of source control. Use a dedicated hostname if other services running on the same host name are untrusted.

See the [server reference](server/API.md) for the data directory, endpoint contract, origin checks, network settings and session scope. Run `node server/backup.ts` for a verified snapshot without live credentials. The Linux deployment includes a daily timer with seven days of local history. A same-disk backup does not cover hardware loss.

## Develop and verify

Run `npm start` for the backend and `npm run dev` in a separate terminal for the development frontend. Use a temporary `DATA_DIR` for development. Keep `PUBLIC_ORIGIN` unset for local HTTP development.

```sh
npm test
npx playwright install chromium webkit
npm run test:e2e
```

Playwright builds the production frontend and starts a fresh loopback server and temporary database per test. The cross-browser tests pair separate caregivers, hand off a timer, persist a photo, check stale edits and remove access. The demo tests cover charts, reports, phone layouts and privacy.

To regenerate the app icons from the original vector, run `node scripts/icons.mjs`. To verify or rebuild the signed shortcut on macOS, see [the shortcut guide](docs/shortcuts.md).

[MIT license](LICENSE)

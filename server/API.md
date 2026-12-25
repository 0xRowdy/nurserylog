# NurseryLog server

One Node.js process serves the built app from `dist/` and one household from SQLite. It needs Node.js 24.12 or newer. The Docker image and `npm ci` include `qr` for private pairing and `@block65/webcrypto-web-push` with `uint8array-extras` for message encryption. Run `node server/index.ts` from the project root after building the web assets.

| Variable | Default | Purpose |
| --- | --- | --- |
| `HOST` | `127.0.0.1` | HTTP bind address |
| `PORT` | `9182` | HTTP port |
| `DATA_DIR` | `./data` | Private persistent directory, outside the web root |
| `PUBLIC_ORIGIN` | unset | Exact browser origin, including a nonstandard port, such as `https://family.example:9443` |
| `VAPID_SUBJECT` | configured origin | Optional contact URI visible to a browser push provider. Use a `mailto:` address or HTTPS URL |
| `BACKUP_DIR` | `DATA_DIR/backups` | Optional existing folder on a separate disk or mounted NAS for verified nightly snapshots |
| `BACKUP_TIME` | `03:10` | Nightly snapshot time (`HH:MM`, 24-hour server local time) or `off` to disable built-in scheduling |
| `BACKUP_RETENTION_DAYS` | `7` | Number of daily UTC snapshot dates to keep (1–365) |

Leave the app bound to loopback behind a private HTTPS reverse proxy. Configure the external origin so cookies are marked Secure and browser writes pass the origin check. With no origin configured, only HTTP loopback hosts are accepted. Proxy event streams without buffering and allow a read timeout longer than 20 seconds.

## Access and recovery

The first start writes a random, single-use setup code to `DATA_DIR/setup-code` with owner-only permissions. It disappears when the household is created. Each paired device receives an HTTP-only, SameSite=Strict session cookie valid for one year. Its path is restricted to `/api/nl/` to reduce accidental sharing. Use a dedicated hostname when other services on the host are untrusted. Browsers share cookies across ports. The database stores hashes of sessions, invitation codes, Home Assistant tokens and shortcut credentials. The live database also holds optional Web Push signing keys, device endpoints and subscription secrets. A person with read access to the database can read family data and photos. Protect the computer and backups with disk encryption and limit access to the service account.

Use the service account and the same `DATA_DIR` and `PUBLIC_ORIGIN` as the server. Run `node server/index.ts pair` in a private terminal for the first-owner QR and backup code. After setup, `node server/index.ts recover` issues a one-use owner QR valid for 15 minutes. This leaves existing sessions active. Append `--image` to either command to write a GIF to stdout. Normal service logs and the public status route never include these credentials.

The QR contains a link to the server root with a `#setup=` or `#join=` fragment. The optional `as=caregiver` or `as=device` fragment field selects the form. The server determines access from the stored invitation. The browser clears the fragment, waits for confirmation and submits the credential in the JSON body. The in-app scanner accepts only matching origin and root-path links. Camera frames stay on-device. Keep links, codes and any exported images private.

The server takes a consistent, verified nightly snapshot off the main thread at `BACKUP_TIME` (default `03:10` server local time, or `off` to disable) and retains `BACKUP_RETENTION_DAYS` UTC dates (default 7). You can also run `node server/backup.ts` directly or trigger a snapshot from **Family → Backups**. Copying only the live database file may miss writes still in the WAL. When `BACKUP_DIR` is set, snapshots are staged and verified locally in `DATA_DIR`, then copied and renamed atomically into `BACKUP_DIR` so SMB/NFS mounts and second disks never run SQLite locks directly and never see partial files. With a new, empty `DATA_DIR`, run `node server/backup.ts restore < snapshot.sqlite` before starting the new service. Both operations clear sessions, invitations, shortcut and Home Assistant tokens, push subscriptions and signing keys from the copy. Restore only trusted backups. Keep the old data directory intact until you have verified the new journal.

## HTTP contract

All relative paths below start with `/api/nl/`. The public status and native integration routes use the full paths shown. Send JSON objects with `Content-Type: application/json`. Browser writes must include the matching `Origin`. Unless specified, requests require the session cookie. Success is HTTP 200 with JSON. Errors return `{ "error": "…" }`. On a 401, clear displayed family records and pair again. On a 409, reload before trying to edit. The shared TypeScript definitions are in [shared/types.ts](../shared/types.ts). Dates use YYYY-MM-DD, times use Unix milliseconds, and measurements use grams, centimeters, milliliters and degrees Celsius regardless of display units.

| Method and path | Body or result |
| --- | --- |
| GET `/api/status` | Public. Returns `{setup}`, true before the first pairing |
| POST `setup` | Public. `{code, name, baby}` creates the household and signs in the owner |
| POST `join` | Public. `{code, name?}` signs in. A new caregiver needs a name |
| POST `invites` | `{device: true}` pairs another device for this caregiver. Only the owner can send `{device: false}` to add a new caregiver. Returns `{code, expiresAt}` for one use within 24 hours |
| DELETE `members/:id` | Owner only. Revokes a caregiver's sessions, device codes and shortcut token. Existing entries retain their author |
| POST `logout` | Ends this session |
| GET `state` | Returns `State` with newest entries first and no embedded photos |
| GET `stream` | Server-sent events. Each message contains the household revision. Refetch state if it changes. A removed caregiver gets a final signal and disconnects |
| PUT `baby` | Owner only. Replaces the `Baby` profile |
| PUT `newborn` | Any paired caregiver. Set `{enabled:boolean}` for the family without changing the saved interval or logging a feed |
| POST `entries` | `EntryInput` with a client-generated UUID. A matching retry returns the existing ID and version. Only one timer per kind can run |
| POST `entries/import` | `{entries: EntryInput[]}` (up to 5,000 historical entries and 8 MB UTF-8 JSON per batch, no running timers or photos). Validates atomically, skips duplicates by ID or structured content fingerprint, preserves newborn mode, and returns `{imported, skipped}` |
| PUT `entries/:id` | Full `EntryInput` plus current `version`. Omit `photo` to keep the existing image, use null to remove it, or pass a JPEG data URL of up to 3 MiB decoded |
| DELETE `entries/:id` | `{version}`. A tombstone prevents delayed retries from recreating the record |
| GET `entries/:id/photo` | Returns the authenticated JPEG with no-store caching |
| GET, POST, DELETE `shortcut-token` | Read `{active}`, issue or rotate a caregiver's `{token}`, or revoke it |
| POST `/api/shortcut` | Native client, bearer token only. Returns `{message}` or plain text when sent `Accept: text/plain` |
| GET, POST, DELETE `home-assistant` | Owner only. Read `{active,lastContact}`, generate or replace a one-time-visible token, or revoke it |
| GET, POST `backups` | Owner only. Read `BackupStatus` (never exposes server paths) or run an immediate off-thread verified snapshot (rate limited to five runs a minute) |
| GET `backups/download` | Owner only. Stream a fresh verified, credential-stripped `.sqlite` snapshot with no-store caching (rate limited to five downloads a minute) |
| GET, POST `/api/home-assistant` | Separate bearer token. Read care times or log a supported action |
| GET, PUT, DELETE `push` | Read, save or remove this device’s Web Push subscription. Returns `{publicKey,preferences}` |
| POST `push/test` | Send a test to this session’s registered device. Limited to five tests a minute |

### Newborn mode

State includes `newborn: {enabled,from,minutes}` and a session-specific `pushEnabled` flag. The mode starts off with `from: "start"` and 120 minutes. A feed write accepts `nextFeed: {from:"start"|"end",minutes:number}` (1–1440 whole minutes) and an optional boolean `newbornEnabled` to change the family mode in the same transaction. Omit the switch to leave it unchanged. Older clients and integrations inherit the saved timing when the mode is enabled.

The latest feed by start time sets the countdown and future defaults. End-based timing waits for a running feed to finish. An untimed feed uses its single logged time. All subscribed devices receive this reminder in place of personal feed intervals, even with updates disabled. During newborn mode a device may subscribe with all three personal options off.

### Home Assistant

Use the [custom integration](../docs/home-assistant.md). Its native client sends `Authorization: Bearer <token>`. GET returns `feed`, `diaper`, `sleep` and `pump`. Each value is null or `{start,end,running}`. Active timers take priority. Optional end times are null. The token has no journal or session access. POST accepts the routine actions listed below except `status`. Each write is attributed to the owner. Any replacement immediately invalidates the previous token. The status timestamp updates at most once per minute.

### Web Push

PUT accepts `{subscription,preferences}`. Use the browser’s serialized PushSubscription and `{updates:boolean,feed:number,diaper:number}`. Intervals are minutes from [the allowed list](../shared/notifications.ts), with zero meaning off. Select at least one alert or use DELETE. GET returns null preferences when disabled. The private signing key, device keys and endpoints are never returned. New journal revisions notify only other caregivers who opted in. Expired and signed-out sessions lose their subscriptions. HTTP 404 and 410 from a provider remove obsolete endpoints. See [notification privacy and delivery](../docs/notifications.md).

### Watch and voice

Send `Authorization: Bearer <token>` with a JSON body such as `{"action":"bottle","amountMl":60}`. A non-browser client can omit the Origin header. Routine actions are `wet`, `dirty`, `both`, `sleep`, `wake`, `bottle`, `nurse-left`, `nurse-right`, `finish-feed`, `pump`, `finish-pump` and `status`. A bottle requires `amountMl`. Finishing a pump accepts an optional `amountMl`. The token grants these actions and a recent-care summary. Accessing the full journal requires a paired browser session.

For growth, send a numeric `value` with `weight` in grams or `length` and `head` in centimeters. Send a `text` field with `visit`, `note`, or `vaccine` for a visit note, general note, or vaccine name. All shortcut writes are attributed to the token owner.

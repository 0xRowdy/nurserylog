# Native companion apps

Two fully native clients for a family's NurseryLog server: SwiftUI in `apps/ios` and Jetpack Compose in `apps/android`. The web app stays at the repository root and remains the reference for wording, layout, colors and behavior. When this document and `src/` disagree about how a screen looks or reads, `src/` wins. When they disagree about platform behavior, this document wins.

No React Native, no WebView screens, no analytics, no third-party network calls. The server needs no changes.

## Repository layout

| Path | Contents |
| --- | --- |
| `src/`, `server/`, `shared/` | Web app, server and the shared TypeScript domain code |
| `apps/contract/fixtures/` | Golden cases generated from `shared/`. Both native cores must reproduce them |
| `apps/ios/` | `NurseryLog.xcodeproj`, app target `NurseryLog`, UI tests `NurseryLogUITests`, Swift package `Core` (`NurseryLogCore`) |
| `apps/android/` | Gradle build with `:core` (pure Kotlin/JVM) and `:app` (Compose) |
| `scripts/native/generate.ts` | Writes tokens, icons, artwork and fixtures. `--check` fails when they are stale |
| `scripts/native/test-server.ts` | Disposable family server with a control port for end-to-end tests |

Never hand-edit a generated file: `Tokens.*`, `Icon.swift`, `ic_*.xml`, `Assets.xcassets`, fixtures. Change the source, then run `node scripts/native/generate.ts`.

## Core module

Pure logic with no UI imports, ported from the TypeScript files below. Keep the same names so the three implementations can be read side by side. Pass the time zone/calendar and `now` in; never read the clock inside a pure function.

| Source | Port |
| --- | --- |
| `shared/types.ts`, `shared/format.ts`, `shared/newborn.ts`, `shared/analytics.ts`, `shared/summary.ts`, `shared/pairing.ts`, `shared/notifications.ts` | Models and functions |
| `src/api.ts` | API client |
| `src/session.ts` | Session: boot, connect, live sync, demo family, saves, sign-out (not import) |
| `src/demo.ts` | Demo family |
| `src/EntryForm.tsx`, `FeedSchedule` in `src/Newborn.tsx`, `server/validate.ts` | `EntryDraft`: form state, defaults, validation and conversion to `LogEntryInput` (an `EntryInput` plus the optional `newbornEnabled`, sent only when the person moved that switch, and `nextFeed` only when they moved the switch or changed the schedule, so the server applies the family's current one) |
| `Report` in `src/Insights.tsx` | Report model to a self-contained, escaped HTML document for printing |

Editing never invents or drops data. PUT replaces the whole stored entry, so a draft carries over every stored field the person has not changed: absent values stay absent (a bottle without `milk`, a pump without `side`), a running timer keeps running, and fields the form doesn't show for that kind (`title`, a wet diaper's `color`) survive. Saving an untouched form sends back exactly what was stored. An absent choice shows as *Not recorded* or as nothing selected. New entries use the web form's defaults. A value from a newer server that this version doesn't know is kept as received until the person picks another.

`EntryDraft` validates everything the browser's `required`, `min`, `max`, `step` and `maxLength` attributes check on the web, not only what `submit()` throws: a medicine or vaccine name, solids food, a temperature, ounces below 16, a newborn interval of 1 to 1440 whole minutes, text lengths, and the numeric ranges in `server/validate.ts`. Demo mode has no server to catch these. Use the server's wording where the web app has none.

Tests load every file in `apps/contract/fixtures` with the zone in `constants.json`. Number formatting follows JavaScript `toFixed` and drops trailing zeros. Localized dates and times use the device locale and are not in the fixtures.

### Talking to the server

- The base address is an `https://` origin, normalized before use: trim spaces, assume `https://` when no scheme is typed, lowercase the scheme and host, drop a trailing slash and a default port. Refuse a path, query, fragment or user name. The server compares `Origin` byte for byte. Plain `http://` is accepted only for `127.0.0.1` and `localhost`. Refuse everything else before sending a code. Keep platform cleartext exceptions limited to loopback.
- Certificates are checked by the platform, including authorities the owner installed on the phone, as a browser does. There is no way to skip a certificate error in the app.
- Status is `GET /api/status`. Everything else is under `/api/nl/`. See [server/API.md](../server/API.md).
- Every request except GET sends `Origin: <base address>`, or the server answers 403.
- `setup` and `join` answer with `Set-Cookie`. Keep only the `name=value` pair, exactly as received (`__Secure-nl=…` or `nl-local=…`), and send it as `Cookie`. Turn off the HTTP stack's own cookie storage, response cache and redirects.
- A session belongs to one exact origin (scheme, host, port). Store them together and attach the cookie only to `/api/nl/` requests for that origin. `status`, `setup` and `join` never carry a cookie, so checking a newly scanned server cannot leak the current family's session.
- The one-time code is spent once `setup` or `join` succeeds. Keep the session in memory from that moment. If saving it to secure storage fails, stay signed in, say so, and retry the save rather than the code.
- Changes to the stored credential run one at a time, and clearing removes only the credential it was asked to clear. A failed clear is reported, never shown as success. When access ends, the journal leaves the screen first, whatever storage does.
- Store the address and session in the iOS Keychain (this device only, after first unlock) or encrypted with an Android Keystore key. Never log them. Exclude them from backups. They stay out of preferences, URLs and crash text.
- Keep journal data and photos in memory only, as the web app does. Nothing about the baby is written to disk.
- `GET stream` is server-sent events: `data: <revision>` lines plus `: keepalive` every 20 seconds. On a revision that differs from the current one, fetch `state`. Ignore a `state` older than the current revision. Keep retrying `state` while an announced revision has not been applied. A 401 on the stream itself ends the session. Reconnect when the stream ends, with backoff up to 20 seconds that resets only after a connection has stayed up, because the server sends a revision at once on every connect. Close it in the background and refresh on return.
- A 401 while live clears everything and returns to Welcome. A late 401 from an earlier sign-in is ignored (`generation` in `session.ts`). The same guard covers successful late work: a background refresh, save, invite or photo that finishes after sign-out, expiry or pairing with another family changes nothing, returns nothing to its caller, schedules nothing and posts nothing. Pairing starts by detaching the previous session.
- An `EntryInput` omits absent fields. `photo` has three states: absent keeps the image, `null` removes it, a `data:image/jpeg;base64,` URL replaces it. The base64 is a single unwrapped line with padding, and the JPEG is at most 3 MiB decoded. PUT adds `version`. PUT and DELETE use the version captured when the form opened, not a newer synced one.
- A failed save keeps the form open. The server accepts a repeated POST only when `id` and every submitted field match the first attempt, so an unchanged form resends the identical payload: same `id`, start, newborn choice and encoded photo.
- Decode unknown JSON fields without failing. An unknown entry `kind` is skipped, never a crash.

### Local reminders

The server speaks Web Push only, and Apple and Google push need a vendor account tied to one publisher, which a self-hosted server cannot hold. The apps schedule reminders on the device instead.

- A device switch, **off by default**, says whether this phone gets alerts at all. It is separate from the system permission and from the three choices below. Nothing is scheduled or posted unless both the switch and the permission are on. The server's `pushEnabled` describes Web Push and is ignored.
- Choices per device: other caregivers' updates (on/off), after a feed, after a diaper (`reminderMinutes`). All three may be off while newborn mode is on, as in `src/Notifications.tsx`. Newborn mode replaces the feed interval with the shared deadline, exactly as `reminderDueAt` does.
- The only trace on disk is what a pending reminder needs: whether it is for a feed or a diaper, and when it is due. iOS keeps that itself. Android forgets alarms on a restart, so the app stores it. Everything is removed on sign-out.
- Android delivers without the exact-alarm permission, so a reminder can be minutes late, and later in deep sleep. The settings screen says so.
- Recompute pending reminders after every state change. Cancel them on sign-out and when a 401 arrives. Schedule only future deadlines.
- A periodic background refresh (`BGAppRefreshTask`, `WorkManager`) fetches `state`, reschedules, and posts one generic alert when an entry whose `updatedBy` is another caregiver is new or has a new version. Deletions carry no author in `state`, so they never alert. The first refresh after turning alerts on only records the baseline. Remember only a revision and a set of short one-way hashes of `id:version` for entries last changed by others, never entries. Alert when the new set contains a hash the old one lacks, so deletions and the person's own edits stay silent.
- Wording follows `public/service-worker.js`. No names, notes or amounts. Tapping opens Today.
- The settings screen says plainly that alerts are scheduled on this phone, that another caregiver's change can arrive late while the app is closed, and to use a separate alarm for time-sensitive care.

## Screens

Same wording, order, icons, colors and radii as the web app at phone width (`@media (max-width: 720px)` in `src/styles.css`). Content icons come from the generated set.

| Screen | Reference | Notes |
| --- | --- | --- |
| Boot | `src/App.tsx` (`phase === 'boot'`) | Mark, Connecting…, the error with Retry connection. Because the address is stored, also offer **Use a different server**, which forgets the saved connection on this phone after a confirmation and opens Connect |
| Connect | `src/Welcome.tsx`, `src/Scan.tsx` | Landscape art on `nightSky` in both themes, demo family, QR scan by camera or image, manual code. See [Connecting](#connecting) |
| Today | `Today` in `src/Journal.tsx`, `src/Newborn.tsx` | Newborn countdown, **Set up feed alerts on this phone** (live family with newborn mode on, while the device switch or the permission is off), last three, sleep estimate, running timers, quick log, recent, totals, coming up |
| Journal | `Journal` in `src/Journal.tsx` | Search, activity, date, photos only, day headings, photo thumbnails |
| Log and edit | `Picker`, `src/EntryForm.tsx`, `FeedSchedule` | Every kind and field, photo capture and choice, re-encoded to JPEG at most 1800 px with metadata removed, delete confirmation, stale-edit error |
| Trends, Growth, Report | `src/Insights.tsx` | Charts drawn natively. Trends selects a day by tapping, dragging or the previous and next buttons, so bars may be narrower than a touch target. Growth has no selection: every measurement is listed below the chart, as on the web. Report prints or saves a PDF through the system print dialog |
| Family | `src/Family.tsx` | Profile, caregivers, invite and link QR codes with share and copy, newborn mode, notifications, backups status and Back up now, report, appearance, privacy, sign out |

Not in the native apps: importing from another app, Home Assistant setup, the Siri shortcut token, downloading a backup file, and the guided tour. Family has one row, **More on the web**, that opens the server address in the browser and names those tools. It is hidden in the demo family, which has no server. The Notifications screen keeps **Send a test notification**, posted locally.

The status line (`Synced`, `Reconnecting`, `Demo`), the paused-updates banner with Retry, the demo banner with Exit demo, and the toasts all carry over.

### Connecting

The web app already knows its server. These apps learn it, so nothing is sent to an address until the person agrees to it.

1. **Welcome** offers *Connect this device* and *Try a demo family*.
2. **Scan** reads a QR code from the camera or an image, or *Enter a code instead* opens the address step. Say that the code comes from the server the first time, and from Family on a connected phone after that.
3. **Address** shows the host. From a QR code it is fixed text with "Only continue if this is your family's server". Entered by hand it is an editable field. *Continue* (`connect-continue`) then sends the first request, `GET /api/status`. An unreachable server shows the error here.
4. A QR code whose kind doesn't match the status returns to Scan with the web app's message for that mismatch.
5. **Form** is the web app's form for that status and code kind: setup asks for the code (unless scanned), your name and the baby's details; joining asks for the code and name by the same rules as `needsName`. Back returns one step at a time and drops the code.

### Navigation and platform behavior

Navigation belongs to the platform. Everything inside a screen matches the web app.

| | iOS | Android |
| --- | --- | --- |
| Top level | `TabView`: Today, Journal, Trends, Family. SF Symbols in the bar. Sidebar-adaptable on iPad | `NavigationBar`, or a navigation rail from 600 dp: Today, Journal, Trends, Family |
| Log activity | A trailing `+` in the navigation bar on Today and Journal, on every iOS version | Floating action button on Today and Journal. It steps aside for the quick log and while someone scrolls down |
| Running timer | iOS 26.1 and later (26.0 can't hide an empty one without rebuilding the tabs): `tabViewBottomAccessory` while a timer runs, with its name, elapsed time and Finish. Absent otherwise. Today's own timer row exists on every version | Today's timer row |
| Trends, Growth, Report | Segmented control at the top of Trends | Same, as a segmented button row |
| Titles | Navigation bar titles. No wordmark bar | Top app bar |
| Sheets | `.sheet` with Cancel and a confirming action, keyboard-safe | `ModalBottomSheet`, as tall as its content. Predictive back works |
| Dates, menus | System pickers and menus | Material pickers and menus |
| Dark theme | Follows the system, with a System, Light, Dark choice in Family | Same. No dynamic color: the palette is the brand |
| Feedback | Haptic on save, start and finish | Same |

### Quality bar

- Text scales with the system setting to the largest accessibility size without clipping or overlap. The last-three panel and quick log reflow.
- Touch targets are at least 44 pt / 48 dp. Primary actions sit within thumb reach.
- VoiceOver and TalkBack: every control has a name, each entry row reads as one element with its author and time, charts expose each value, timers don't announce every second.
- Contrast is at least 4.5:1 for text in both themes. Color never carries meaning alone.
- Reduce Motion is respected. Digits are tabular.
- Safe areas, landscape, small phones (320 pt / 320 dp wide) and tablets have no clipping.
- Sensitive values (codes, tokens) never reach logs, screenshots in the app switcher excepted.

### Identifiers for tests

Use the same accessibility identifier (iOS) and test tag (Android, exposed as resource IDs) on both platforms.

`boot-retry`, `boot-switch`, `boot-switch-confirm`, `welcome-connect`, `welcome-demo`, `connect-manual`, `connect-continue`, `field-address`, `field-code`, `field-name`, `field-baby`, `field-birth`, `connect-submit`, `tab-today`, `tab-journal`, `tab-trends`, `tab-family`, `log-activity`, `quick-<kind>`, `quick-more`, `pick-<kind>`, `last-feed`, `last-diaper`, `last-sleep`, `next-feed`, `feed-alerts`, `timer-<kind>`, `timer-accessory`, `entry-row`, `status`, `sync-error`, `sync-retry`, `demo-exit`, `field-amount`, `field-note`, `field-title`, `choice-<value>`, `entry-save`, `entry-stop`, `entry-delete`, `entry-delete-confirm`, `entry-reopen`, `form-error`, `journal-search`, `journal-kind`, `journal-date`, `journal-photos`, `insights-trends`, `insights-growth`, `insights-report`, `trends-metric`, `trends-range`, `chart`, `report-print`, `family-invite`, `family-link`, `family-newborn`, `family-notifications`, `family-backups`, `family-profile`, `family-appearance`, `family-web`, `family-signout`, `signout-confirm`, `alerts-switch`, `alerts-test`, `pairing-code`, `toast`.

Debug builds also take `-nl-demo`, `-nl-reset`, `-nl-appearance light|dark`, `-nl-still` and `-nl-notifications-stuck` (iOS launch arguments) or `nl-demo`, `nl-reset` and `nl-appearance` (Android intent extras).

## Identity and versions

| | iOS | Android |
| --- | --- | --- |
| Identifier | `dev.nurserylog.app` | `dev.nurserylog.app` |
| Minimum | iOS 18, iPhone and iPad | API 26 |
| Language mode | Swift 6, strict concurrency | Kotlin, `allWarningsAsErrors` |
| Dependencies | Apple frameworks only | AndroidX, Compose Material 3, CameraX, OkHttp, kotlinx.serialization, ZXing core. No Google Play services |

Signing and store distribution are outside the repository. Debug builds run on simulators and emulators without credentials.

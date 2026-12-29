---
name: verify-native
description: >-
  Drive the native NurseryLog apps the way a parent does and prove a change works on a real screen.
  Use after changing anything under apps/, or shared/ and server/ code the apps depend on, when a change needs
  more than the automated tiers: layout, dark mode, large text, two caregivers at once, going offline, alerts,
  the camera or printing, on an iOS simulator or an Android emulator.
---

# Verify the native apps by using them

The automated tiers in the [verify skill](../verify/SKILL.md) come first. This skill is for what they can't show. [apps/SPEC.md](../../../apps/SPEC.md) says how the apps must behave, `src/` how they must look.

## 1. Launch

Start a disposable family server. It runs the production server code on loopback with a temporary journal. Pick free ports: two people on one server spoil each other's results.

```sh
node scripts/native/test-server.ts --port 9200 --control 9201 --scenario family
```

It is ready when it prints one JSON line. That line holds one-use codes: `owner` signs in as Sam, `partner` as Alex, `caregiver` adds somebody new. `POST /scenario` with `new`, `empty`, `family` or `newborn` wipes the journal and prints fresh codes.

**iOS.** Keep code signing on. An unsigned build can't use the Keychain, and every launch then shows "couldn't save your sign-in".

```sh
xcodebuild build -project apps/ios/NurseryLog.xcodeproj -scheme NurseryLog -destination 'platform=iOS Simulator,name=iPhone 18 Pro' -derivedDataPath apps/ios/build
xcrun simctl install booted apps/ios/build/Build/Products/Debug-iphonesimulator/NurseryLog.app
```

**Android.** The emulator reaches the server through `adb reverse`, because the server only answers loopback names.

```sh
cd apps/android && ./gradlew :app:installDebug
adb reverse tcp:9200 tcp:9200 && adb reverse tcp:9201 tcp:9201
```

Debug builds take these on launch. Release builds ignore them.

| | iOS launch argument | Android intent extra |
| --- | --- | --- |
| Demo family, no server | `-nl-demo` | `nl-demo` |
| Forget everything first | `-nl-reset` | `nl-reset` |
| Force a theme | `-nl-appearance light` | `nl-appearance` |
| No animations | `-nl-still` | the emulator's animation scales |
| iOS never answers about notifications | `-nl-notifications-stuck` | |

To sign in, choose **Connect this device → Enter a code instead** and type `http://127.0.0.1:9200` and a code.

## 2. Doctor

Run this before trusting a strange result.

```sh
curl -s http://127.0.0.1:9201/health                       # ok, and the scenario you expect
xcodebuild -checkFirstLaunchStatus; echo $?                # 0, or simctl hangs forever
adb reverse --list                                         # both ports
```

## 3. Drive

Use the T3 Code device tools when they are there, so the person can watch; otherwise the platform's own. Find controls by the identifiers in the table at the end of [apps/SPEC.md](../../../apps/SPEC.md), which are the same on both platforms. Close an `agent-device` session before running instrumented tests: UIAutomator can't share the emulator with it.

The control server plays everybody else:

```sh
C=http://127.0.0.1:9201; H='Content-Type: application/json'
curl -s -XPOST -H "$H" $C/partner -d '{"entry":{"kind":"sleep","running":true}}'   # Alex starts a timer
curl -s -XPOST -H "$H" $C/partner/finish -d '{"kind":"sleep"}'                     # and stops it
curl -s -XPOST -H "$H" $C/revoke -d '{"name":"Alex"}'                              # the owner removes Alex
curl -s -XPOST -H "$H" $C/offline -d '{"offline":true}'                            # the server disappears
curl -s $C/state                                                                  # what was really stored
```

### What to try for a change in…

| Area | Try | Proof |
| --- | --- | --- |
| Pairing, session | Wrong, used and mismatched codes; relaunch; removal with a sheet open; offline sign-out | Nothing reaches the server before Continue; the journal is gone after access ends |
| Entry form | Save an untouched entry logged elsewhere; retry a save after `/offline`; let Alex change the entry while it is open; type `١٫٥` | `/state` shows one entry with exactly the old values, and 1.5 rather than 15 |
| Today, Journal | Alex logs while another tab is open, then switch, six times; 20,000 entries | The app answers at once and CPU use falls back |
| Newborn mode | Alex changes the schedule while a new feed form is open | Saving untouched leaves the family's schedule alone |
| Alerts | Test alert; a one-minute reminder with the app closed; sign out | It arrives, and nothing arrives after sign-out |
| Trends, Report | Compare text with the web demo at `/#demo`; a reversed range; print a two-month report | Same numbers; headings on every page |
| Any screen | Dark theme; largest text; 320 pt wide; landscape; tablet; read the accessibility tree | No clipping, no word broken in the middle, every control named |

## 4. Evidence

Save screenshots and server state under `test-results/native-manual/`, which git ignores. Show the action and its result, not only the last screen. Check the stored state as well as the picture. Say what a simulator can't prove: camera scanning, haptics, spoken VoiceOver or TalkBack, background refresh started by the system, true frame rates.

## 5. Clean up

Stop only the server you started. Put text size, theme, rotation, time zone and clock back. Delete `apps/ios/build` if you don't need it. Shut down simulators you booted: on a busy Mac, several of them push gigabytes to disk.

## Traps that cost hours

- **iOS lists.** A `LazyVStack` in a scroll view whose rows differ in height can lay out forever on iOS 26.5 and freeze the app when its rows change. Use a plain stack with pages, as `JournalView` and `PagedRows` do.
- **Conditional padding in SwiftUI.** Padding around a view that may be empty still takes space.
- **Android 17** needs permission before the first request to a server on the home network.
- **`AtomicFile` on Android** only logs failed writes and deletes. Credentials need real errors.
- **Generated files.** Change `DESIGN.md`, the web icons or `shared/`, then run `node scripts/native/generate.ts`. Never edit tokens, icons or fixtures by hand.
- **SwiftUI's clock.** Totals and estimates take `Date.now` when the journal or the minute changes. `app.now` can be 15 seconds older than an entry that just arrived, which then doesn't count until the next minute.
- **Android 8** is the oldest version. Its plain emulator image has no WebView, so there is no printing, and its screen of 731 dp is the shortest one the tests see.
- **Emoji and limits.** The server counts UTF-16 units, so the apps must too.

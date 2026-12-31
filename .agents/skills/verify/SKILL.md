---
name: verify
description: >-
  Verify changes in NurseryLog before finishing a task, opening a PR, or claiming a fix works.
  Use when running builds, unit/backend tests, Playwright mobile browser E2E tests (Chromium and WebKit),
  Home Assistant container tests, Docker kit checks, Apple Shortcut verification, or the native iOS and Android
  builds, tests and end-to-end suites.
---

# Verify NurseryLog

Run fresh verification commands matched to what changed using [verify.sh](./scripts/verify.sh) (the same runner invoked by `.github/workflows/ci.yml`). Never report a check as passing without running it after the final edit.

## Prerequisites

- **Node.js >= 24.12** (native TypeScript execution and `node:sqlite`).
- If `node_modules` is missing (for example in a fresh worktree), install cleanly first:
  ```sh
  npm ci --ignore-scripts
  ```
- If Playwright browsers are missing for E2E tests:
  ```sh
  npx playwright install --with-deps chromium webkit
  ```

## Quick Routing: What to Run

| Changed area | Required checks |
| --- | --- |
| `shared/**`, `server/**`, `tsconfig.json` | `sh .agents/skills/verify/scripts/verify.sh backend` and `native-contract` (+ `ios` and `android` if `shared/` behavior or the API changed; + `mobile` if API/validation/auth/state changed; + `home-assistant` or `docker-kit` if `server/` imports changed; + `home-assistant` if `server/index.ts` Home Assistant routes changed) |
| `src/**`, `index.html`, `public/**`, `DESIGN.md`, `playwright.config.ts`, `tests/e2e/**` | `sh .agents/skills/verify/scripts/verify.sh backend`, `mobile` and `native-contract` |
| `apps/ios/**` | `sh .agents/skills/verify/scripts/verify.sh ios` and `ios-e2e` (macOS with Xcode 27) |
| `apps/android/**` | `sh .agents/skills/verify/scripts/verify.sh android` and `android-e2e` (Android SDK and a running emulator) |
| `apps/contract/**`, `apps/SPEC.md`, `scripts/native/**` | `sh .agents/skills/verify/scripts/verify.sh native-contract`, then both native platforms |
| `tests/*.test.ts` | `sh .agents/skills/verify/scripts/verify.sh backend` |
| `home-assistant/**`, `vite.config.ts` | `sh .agents/skills/verify/scripts/verify.sh backend`, `mobile`, and `home-assistant` (requires Docker) |
| `Dockerfile`, `.dockerignore`, `package.json`, `package-lock.json`, `deploy/install.sh` | `sh .agents/skills/verify/scripts/verify.sh backend`, `home-assistant` (Docker), and `docker-kit` (Linux Docker host) |
| `docs/hosting.md`, `docs/home-assistant.md`, `docs/notifications.md`, `scripts/docker-kit.sh`, `tests/docker-kit.sh` | `sh .agents/skills/verify/scripts/verify.sh docker-kit` (Linux Docker host) |
| `scripts/shortcuts/**`, `public/Baby Care.shortcut`, `server/index.ts` (shortcut routes) | `sh .agents/skills/verify/scripts/verify.sh shortcut` (macOS only), `node --test tests/server.test.ts` |
| `.agents/skills/verify/**`, `.github/workflows/ci.yml` | `sh .agents/skills/verify/scripts/verify.sh skill` |
| `compose.yaml`, `deploy/nurserylog.service`, `deploy/nurserylog-backup.service`, `deploy/nurserylog-backup.timer` | No automated tier; review manually |
| Full CI parity (`.github/workflows/ci.yml`) | Run `skill`, `backend`, `mobile`, `home-assistant`, and `docker-kit` (`verify.sh all` runs local non-Docker checks: `skill`, `backend`, `mobile`, plus `shortcut` on macOS) |

## Verification Tiers

### 1. Skill integrity check

```sh
sh .agents/skills/verify/scripts/verify.sh skill
```

Validates `SKILL.md` frontmatter, shell syntax of the verification and deployment scripts, every `verify.sh` mode referenced in `SKILL.md` and `.github/workflows/ci.yml`, every concrete repo path and npm script referenced in `SKILL.md`, and runtime `node_modules` parity with `Dockerfile`.

### 2. Typecheck, production build, and backend tests (~1 s)

```sh
sh .agents/skills/verify/scripts/verify.sh backend
```

Runs `npm run build` (`tsc --noEmit && vite build`, including `dist/NurseryLog-Home-Assistant.zip`) and `npm test` (`node --test tests/*.test.ts`). Run a single suite while iterating:

```sh
node --test tests/server.test.ts
```

### 3. Mobile and desktop browser E2E tests (~25 s)

```sh
sh .agents/skills/verify/scripts/verify.sh mobile
```

Runs `npm run test:e2e -- --workers=2 --forbid-only` across **both** `chromium` (`Pixel 7`) and `webkit` (`iPhone 15`) against isolated loopback servers (`tests/e2e/fixture.ts`, prebuilt by `tests/e2e/build.ts`). Target a single test while iterating:

```sh
npx playwright test tests/e2e/features.spec.ts -g "pattern"
```

Checks to keep green when changing UI:
- Zero horizontal overflow (`scrollWidth - innerWidth <= 1`, including open `<dialog>` sheets) from `320px` up to desktop widths in both light and dark themes.
- On WebKit, `page.route` can miss same-origin/Service Worker fetches; simulate network errors by wrapping `window.fetch` in `page.evaluate(...)` (see `tests/e2e/features.spec.ts`).
- Inspect saved Playwright traces under `test-results/` if a browser test fails.

### 4. Home Assistant integration (requires Docker)

```sh
sh .agents/skills/verify/scripts/verify.sh home-assistant
```

Runs `sh tests/home-assistant.sh`, which builds the production Docker image, runs NurseryLog with `--read-only` rootfs, extracts `dist/NurseryLog-Home-Assistant.zip`, and exercises it inside a disposable Home Assistant Core container (`tests/home-assistant.py`). To match CI's pinned Home Assistant Core image locally, set `HA_IMAGE` to the digest in `.github/workflows/ci.yml` (otherwise it defaults to `ghcr.io/home-assistant/home-assistant:stable`).

### 5. Production Docker runtime and offline kit (Linux Docker host only)

`Dockerfile` copies only explicit production runtime packages (`qr`, `@block65`, `uint8array-extras`) into the final image; frontend-only packages (such as `fflate`) must stay browser-bundled in `dist/` and never be imported by `server/`.

```sh
sh .agents/skills/verify/scripts/verify.sh docker-kit [amd64|arm64]
```

Requires a **Linux Docker host** (not macOS Docker Desktop) because `deploy/install.sh` uses `--network host` and Linux UID/mode bind-mount checks. Uses an isolated temporary Buildx `docker-container` builder and temp output directory (preserving any existing release tarballs or image tags), runs `scripts/docker-kit.sh` and `tests/docker-kit.sh` (read-only rootfs, non-root user, QR pairing GIF, Secure cookies, restart persistence, `server/backup.ts` snapshot/restore, and owner recovery), and cleans up temporary resources on exit or signal. Override the loopback test port with `DOCKER_KIT_PORT` (defaults to `19182`).

### 6. Apple Shortcuts (macOS only)

```sh
sh .agents/skills/verify/scripts/verify.sh shortcut
```

Runs `python3 scripts/shortcuts/verify.py` to verify the signed AEA archive in `public/Baby Care.shortcut` against `scripts/shortcuts/build.py`, all 18 shortcut actions, and blank setup fields. Exits non-zero on non-macOS hosts.

### 7. Native apps

```sh
sh .agents/skills/verify/scripts/verify.sh native-contract   # ~1 s, any OS
sh .agents/skills/verify/scripts/verify.sh ios               # Core tests and a build, macOS with Xcode 27
sh .agents/skills/verify/scripts/verify.sh ios-e2e
sh .agents/skills/verify/scripts/verify.sh android           # core tests, lint, debug and minified release builds
sh .agents/skills/verify/scripts/verify.sh android-e2e       # needs a running emulator
```

`native-contract` fails when design tokens, icons, artwork or golden fixtures no longer match the web code. Fix it with `node scripts/native/generate.ts`, then run both platforms: their cores must reproduce the new fixtures. The end-to-end tiers start a disposable family server through `scripts/native/e2e.sh` on ports 9190 and 9191, so only one can run at a time. Choose another simulator with `IOS_DESTINATION`, another emulator with `ANDROID_SERIAL`. Results go to `test-results/`. On GitHub only, an iPhone test that fails gets one more try. If it then passes, the job shows a warning, lists it in its summary and uploads both result bundles.

For anything these can't show (look, large text, alerts, two caregivers, printing), use the [verify-native skill](../verify-native/SKILL.md).

## Reporting Results

Report verification concisely with:
1. Exact commands run and pass/fail counts (for example, `npm test` 41/41, `npm run test:e2e` 40/40 across Chromium and WebKit).
2. Any tier skipped (for example, Linux-only `docker-kit`, Docker `home-assistant`, or macOS-only `shortcut` and `ios`) and why.
3. Confirmation that `git status -s` is clean (noting that gitignored outputs like `dist/`, `test-results/`, and `playwright-report/` are expected after local runs).

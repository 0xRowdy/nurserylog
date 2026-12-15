---
name: verify
description: >-
  Verify changes in OpenBabyBuddy before finishing a task, opening a PR, or claiming a fix works.
  Use when running builds, unit/backend tests, Playwright mobile browser E2E tests (Chromium and WebKit),
  Home Assistant container tests, Docker kit checks, or Apple Shortcut verification.
---

# Verify OpenBabyBuddy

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
| `shared/**`, `server/**` | `sh .agents/skills/verify/scripts/verify.sh backend` (+ `mobile` if API, validation, auth, or state changed) |
| `src/**`, `index.html`, `public/**`, `DESIGN.md` | `sh .agents/skills/verify/scripts/verify.sh backend` and `mobile` |
| `home-assistant/**`, `vite.config.ts`, `/api/home-assistant` | `sh .agents/skills/verify/scripts/verify.sh backend` and `home-assistant` (requires Docker) |
| `Dockerfile`, `deploy/**`, `package.json` | `sh .agents/skills/verify/scripts/verify.sh backend` and `docker-kit` (requires Docker) |
| `scripts/shortcuts/**`, `public/Baby Care.shortcut`, `/api/shortcut` | `sh .agents/skills/verify/scripts/verify.sh shortcut` (macOS only), `node --test tests/server.test.ts` |
| `.agents/skills/verify/**`, `.github/workflows/ci.yml` | `sh .agents/skills/verify/scripts/verify.sh skill` |
| Before PR / merge (matches `.github/workflows/ci.yml`) | `sh .agents/skills/verify/scripts/verify.sh all`, plus `home-assistant` and `docker-kit` when Docker is available |

## Verification Tiers

### 1. Skill integrity check

```sh
sh .agents/skills/verify/scripts/verify.sh skill
```

Validates `SKILL.md` frontmatter, `scripts/verify.sh` shell syntax, and that every referenced test file, script, and npm command still exists.

### 2. Typecheck, production build, and backend tests (~1 s)

```sh
sh .agents/skills/verify/scripts/verify.sh backend
```

Runs `npm run build` (`tsc --noEmit && vite build`, including `dist/OpenBabyBuddy-Home-Assistant.zip`) and `npm test` (`node --test tests/*.test.ts`). Run a single suite while iterating:

```sh
node --test tests/server.test.ts
```

### 3. Mobile and desktop browser E2E tests (~25 s)

```sh
sh .agents/skills/verify/scripts/verify.sh mobile
```

Runs `npm run test:e2e -- --workers=2 --forbid-only` across **both** `chromium` (`Pixel 7`) and `webkit` (`iPhone 15`) against isolated loopback servers (`tests/e2e/fixture.ts`). Target a single test while iterating:

```sh
npx playwright test tests/e2e/features.spec.ts -g "pattern"
```

Checks to keep green when changing UI:
- Zero horizontal overflow (`scrollWidth - innerWidth <= 1`, including open `<dialog>` sheets) across `320px`, `768px`, and `1240px` viewports and both light/dark themes.
- On WebKit, `page.route` can miss same-origin/Service Worker fetches; simulate network errors by wrapping `window.fetch` in `page.evaluate(...)` (see `tests/e2e/features.spec.ts`).
- Inspect saved Playwright traces under `test-results/` if a browser test fails.

### 4. Home Assistant integration (requires Docker)

```sh
sh .agents/skills/verify/scripts/verify.sh home-assistant
```

Runs `sh tests/home-assistant.sh`, which builds the production Docker image, runs OpenBabyBuddy with `--read-only` rootfs, extracts `dist/OpenBabyBuddy-Home-Assistant.zip`, and exercises it inside a disposable Home Assistant Core container (`tests/home-assistant.py`).

### 5. Production Docker runtime and offline kit (requires Docker)

`Dockerfile` copies only explicit production runtime packages (`qr`, `@block65`, `uint8array-extras`) into the final image; frontend-only packages (such as `fflate`) must stay browser-bundled in `dist/` and never be imported by `server/`.

```sh
sh .agents/skills/verify/scripts/verify.sh docker-kit
```

Builds the offline Linux kit (`scripts/docker-kit.sh`), extracts it to a temporary directory, runs `tests/docker-kit.sh` (verifying read-only rootfs, non-root user, QR pairing GIF, Secure cookies, restart persistence, `server/backup.ts` snapshot/restore, and owner recovery), and cleans up temporary tarballs and images.

### 6. Apple Shortcuts (macOS only)

```sh
sh .agents/skills/verify/scripts/verify.sh shortcut
```

Runs `python3 scripts/shortcuts/verify.py` to verify the signed AEA archive in `public/Baby Care.shortcut` against `scripts/shortcuts/build.py`, all 18 shortcut actions, and blank setup fields.

## Reporting Results

Report verification concisely with:
1. Exact commands run and pass/fail counts (for example, `npm test` 41/41, `npm run test:e2e` 40/40 across Chromium and WebKit).
2. Any tier skipped (for example, Docker or macOS-only checks unavailable in the current environment) and why.
3. Confirmation that `git status -s` contains no stray build or test artifacts.

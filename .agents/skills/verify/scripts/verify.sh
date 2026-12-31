#!/bin/sh
# Shared verification runner for the NurseryLog verify skill and CI workflow.
set -eu
unset CDPATH

ROOT=$(cd -- "$(dirname "$0")/../../../.." && pwd)
cd "$ROOT"

usage() {
  printf 'Usage: sh .agents/skills/verify/scripts/verify.sh <skill|backend|mobile|home-assistant|docker-kit [amd64|arm64]|shortcut|native-contract|ios|ios-e2e|android|android-e2e|all>\n' >&2
  exit 2
}

require_node_modules() {
  if [ ! -d "$ROOT/node_modules" ]; then
    printf 'Missing node_modules. Run: npm ci --ignore-scripts\n' >&2
    exit 1
  fi
}

check_skill() {
  for script in \
    .agents/skills/verify/scripts/verify.sh \
    scripts/docker-kit.sh \
    scripts/native/e2e.sh \
    tests/docker-kit.sh \
    tests/home-assistant.sh \
    deploy/install.sh
  do
    sh -n "$script"
  done

  node --input-type=module -e '
    import assert from "node:assert/strict"
    import { readFileSync, statSync } from "node:fs"

    const skillPath = ".agents/skills/verify/SKILL.md"
    const scriptPath = ".agents/skills/verify/scripts/verify.sh"
    const ciPath = ".github/workflows/ci.yml"

    const skill = readFileSync(skillPath, "utf8")
    const frontmatterMatch = skill.match(/^---\n([\s\S]*?)\n---\n/)
    assert(frontmatterMatch, "Missing YAML frontmatter in " + skillPath)

    // Parse simple YAML frontmatter (single-line and folded/literal multiline scalars).
    const lines = frontmatterMatch[1].split("\n")
    const meta = {}
    for (let i = 0; i < lines.length; i++) {
      const m = lines[i].match(/^([a-zA-Z0-9_-]+):(.*)$/)
      if (!m) continue
      const key = m[1]
      const rest = m[2].trim()
      if (/^[>|][+-]?$/.test(rest)) {
        const block = []
        while (i + 1 < lines.length && (/^\s+/.test(lines[i + 1]) || lines[i + 1] === "")) {
          block.push(lines[++i].trim())
        }
        meta[key] = block.join(" ").trim()
      } else {
        meta[key] = rest.replace(/^["'\'']|["'\'']$/g, "").trim()
      }
    }
    assert.equal(meta.name, "verify", "Skill frontmatter must declare name: verify")
    assert(meta.description && meta.description.length > 20, "Skill frontmatter must declare a non-empty description")

    // Verify all verify.sh modes referenced in SKILL.md and ci.yml exist in verify.sh.
    const scriptText = readFileSync(scriptPath, "utf8")
    const caseBlock = scriptText.match(/case "\$mode" in([\s\S]*?)esac/)
    assert(caseBlock, "Missing mode case block in " + scriptPath)
    const handledModes = new Set(
      [...caseBlock[1].matchAll(/^\s*([a-z][a-z0-9-]*)\)/gm)].map(m => m[1])
    )
    const ciText = readFileSync(ciPath, "utf8")
    for (const [label, text] of [[skillPath, skill], [ciPath, ciText]]) {
      for (const match of text.matchAll(/verify\.sh\s+([a-z][a-z0-9-]*)/g)) {
        const mode = match[1]
        assert(handledModes.has(mode), `Unhandled verify.sh mode "${mode}" referenced in ${label}`)
      }
    }

    // Verify every concrete repo path backticked in SKILL.md exists on disk.
    const topFiles = new Set([
      "Dockerfile", "DESIGN.md", "PRODUCT.md", "README.md", "LICENSE",
      "package.json", "package-lock.json", "tsconfig.json", "vite.config.ts",
      "playwright.config.ts", "compose.yaml", "index.html", ".dockerignore",
    ])
    const generatedPrefixes = ["dist/", "test-results/", "playwright-report/", "node_modules/"]
    const checkedPaths = new Set()
    for (const match of skill.matchAll(/`([^`\n]+)`/g)) {
      const token = match[1].trim()
      if (/[*<>|$\s]/.test(token) && !token.endsWith(".shortcut")) continue
      if (token.startsWith("http") || token.startsWith("--") || token.startsWith("./")) continue
      const isCandidate = topFiles.has(token) || (/^(?:\.?[a-zA-Z0-9_-]+\/)/.test(token) && !token.startsWith("/"))
      if (!isCandidate) continue
      if (generatedPrefixes.some(prefix => token === prefix || token.startsWith(prefix))) continue
      checkedPaths.add(token)
    }
    assert(checkedPaths.size >= 10, "Expected at least 10 concrete repo paths in " + skillPath)
    for (const p of checkedPaths) {
      const info = statSync(p)
      if (p.endsWith("/")) assert(info.isDirectory(), "Expected directory: " + p)
      else assert(info.isFile(), "Expected regular file: " + p)
    }

    // Verify every npm script referenced in SKILL.md exists in package.json.
    const pkg = JSON.parse(readFileSync("package.json", "utf8"))
    const npmScripts = new Set(["test"])
    for (const match of skill.matchAll(/\bnpm run ([a-zA-Z0-9:_-]+)/g)) npmScripts.add(match[1])
    for (const name of npmScripts) {
      assert(typeof pkg.scripts?.[name] === "string" && pkg.scripts[name].trim(), "Missing npm script: " + name)
    }

    // Verify Dockerfile runtime packages match the list documented in SKILL.md.
    const dockerfile = readFileSync("Dockerfile", "utf8")
    const copiedPkgs = [...dockerfile.matchAll(/COPY --from=build \/app\/node_modules\/([^\s]+)/g)].map(m => m[1])
    assert(copiedPkgs.length > 0, "Expected copied runtime node_modules in Dockerfile")
    for (const mod of copiedPkgs) {
      assert(skill.includes("`" + mod + "`"), `Dockerfile runtime dependency ${mod} is not documented in ${skillPath}`)
    }

    // The native skill is checked the same way: metadata, runner modes, npm scripts are the only shared parts.
    const nativePath = ".agents/skills/verify-native/SKILL.md"
    const native = readFileSync(nativePath, "utf8")
    assert(/^---\nname: verify-native\n/.test(native), "Skill frontmatter must declare name: verify-native")
    for (const match of native.matchAll(/`(apps\/[^`\s*<>]+|scripts\/[^`\s*<>]+)`/g)) {
      if (match[1] !== "apps/ios/build") statSync(match[1])
    }
    for (const match of native.matchAll(/node (scripts\/[\w/.-]+)/g)) statSync(match[1])
    for (const match of native.matchAll(/\]\((\.\.\/[^)#]+)/g)) statSync(".agents/skills/verify-native/" + match[1])

    console.log(`Verified skill metadata, ${checkedPaths.size} referenced paths, ${handledModes.size} runner modes, npm scripts, and Dockerfile runtime packages.`)
  '
}

check_backend() {
  require_node_modules
  npm run build
  npm test
}

check_mobile() {
  require_node_modules
  npm run test:e2e -- --workers=2 --forbid-only
}

check_home_assistant() {
  sh tests/home-assistant.sh
}

check_docker_kit() {
  if [ "$(uname -s)" != "Linux" ]; then
    printf 'Docker kit verification requires a Linux Docker host (deploy/install.sh uses --network host and Linux UID/mode checks).\n' >&2
    exit 1
  fi
  raw_arch=${1:-$(uname -m)}
  case "$raw_arch" in
    x86_64|amd64) arch=amd64 ;;
    aarch64|arm64) arch=arm64 ;;
    *) printf 'Unsupported architecture "%s". Use amd64 or arm64.\n' "$raw_arch" >&2; exit 2 ;;
  esac
  port=${DOCKER_KIT_PORT:-19182}
  name="NurseryLog-linux-$arch"
  work=$(mktemp -d)
  builder="nl-kit-$$"
  had_image=0
  if docker image inspect "nurserylog:kit-$arch" >/dev/null 2>&1; then
    had_image=1
  fi
  cleaned=0
  cleanup() {
    [ "$cleaned" = 0 ] || return 0
    cleaned=1
    docker buildx rm -f "$builder" >/dev/null 2>&1 || true
    if [ "$had_image" = 0 ]; then
      docker image rm -f "nurserylog:kit-$arch" >/dev/null 2>&1 || true
    fi
    rm -rf "$work"
  }
  trap cleanup EXIT
  trap 'cleanup; exit 129' HUP
  trap 'cleanup; exit 130' INT
  trap 'cleanup; exit 143' TERM

  docker buildx create --name "$builder" --driver docker-container --bootstrap >/dev/null
  OUT_DIR="$work" BUILDX_BUILDER="$builder" sh scripts/docker-kit.sh "$arch"
  mkdir -p "$work/kit"
  tar -xzf "$work/$name.tar.gz" -C "$work/kit"
  sh tests/docker-kit.sh "$work/kit/$name" "$port"
}

check_shortcut() {
  if [ "$(uname -s)" != "Darwin" ]; then
    printf 'Apple Shortcut verification requires macOS (aea and aa tools).\n' >&2
    exit 1
  fi
  python3 scripts/shortcuts/verify.py
}

check_native_contract() {
  require_node_modules
  node scripts/native/generate.ts --check
}

require_xcode() {
  if [ "$(uname -s)" != "Darwin" ]; then
    printf 'iOS verification requires macOS with Xcode 27.\n' >&2
    exit 1
  fi
  # With setup unfinished, simctl and xcodebuild wait forever on a hidden prompt.
  if ! xcodebuild -checkFirstLaunchStatus >/dev/null 2>&1; then
    printf 'Finish Xcode setup first: sudo xcodebuild -runFirstLaunch\n' >&2
    exit 1
  fi
}

check_ios() {
  require_xcode
  (cd apps/ios/Core && swift test)
  xcodebuild build-for-testing -project apps/ios/NurseryLog.xcodeproj -scheme NurseryLog \
    -destination 'generic/platform=iOS Simulator' -derivedDataPath apps/ios/build -quiet
}

check_android() {
  (cd apps/android && ./gradlew :core:build :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease)
}

[ "$#" -ge 1 ] || usage
mode=$1
case "$mode" in
  skill) [ "$#" -eq 1 ] || usage; check_skill ;;
  backend) [ "$#" -eq 1 ] || usage; check_backend ;;
  mobile) [ "$#" -eq 1 ] || usage; check_mobile ;;
  home-assistant) [ "$#" -eq 1 ] || usage; check_home_assistant ;;
  docker-kit) [ "$#" -le 2 ] || usage; check_docker_kit "${2:-}" ;;
  shortcut) [ "$#" -eq 1 ] || usage; check_shortcut ;;
  native-contract) [ "$#" -eq 1 ] || usage; check_native_contract ;;
  ios) [ "$#" -eq 1 ] || usage; check_ios ;;
  ios-e2e) shift; require_xcode; sh scripts/native/e2e.sh ios "$@" ;;
  android) [ "$#" -eq 1 ] || usage; check_android ;;
  android-e2e) shift; sh scripts/native/e2e.sh android "$@" ;;
  all)
    [ "$#" -eq 1 ] || usage
    check_skill
    check_backend
    check_mobile
    check_native_contract
    if [ "$(uname -s)" = "Darwin" ]; then
      check_shortcut
    else
      printf 'SKIPPED: shortcut (requires macOS aea/aa tools).\n'
    fi
    printf 'NOTE: Container tiers (home-assistant, docker-kit) and native app tiers (ios, ios-e2e, android, android-e2e) are not run by "all"; run them separately when their toolchains are available.\n'
    ;;
  *) usage ;;
esac

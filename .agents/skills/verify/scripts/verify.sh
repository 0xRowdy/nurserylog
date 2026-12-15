#!/bin/sh
# Shared verification runner for the OpenBabyBuddy verify skill and CI workflow.
set -eu

ROOT=$(CDPATH= cd -- "$(dirname "$0")/../../../.." && pwd)
cd "$ROOT"

usage() {
  printf 'Usage: sh .agents/skills/verify/scripts/verify.sh <skill|backend|mobile|home-assistant|docker-kit|shortcut|all> [arg]\n' >&2
  exit 2
}

check_skill() {
  sh -n .agents/skills/verify/scripts/verify.sh
  node --input-type=module -e '
    import assert from "node:assert/strict"
    import { existsSync, readFileSync } from "node:fs"

    const skillPath = ".agents/skills/verify/SKILL.md"
    const skill = readFileSync(skillPath, "utf8")
    const frontmatter = skill.match(/^---\n([\s\S]*?)\n---\n/)
    assert(frontmatter, "Missing YAML frontmatter in " + skillPath)
    assert(/^name:\s*verify$/m.test(frontmatter[1]), "Skill frontmatter must declare name: verify")
    assert(/^description:\s*\S/m.test(frontmatter[1]), "Skill frontmatter must declare a description")

    const requiredFiles = [
      ".agents/skills/verify/scripts/verify.sh",
      ".github/workflows/ci.yml",
      "Dockerfile",
      "package.json",
      "playwright.config.ts",
      "scripts/docker-kit.sh",
      "scripts/shortcuts/build.py",
      "scripts/shortcuts/verify.py",
      "tests/docker-kit.sh",
      "tests/e2e/fixture.ts",
      "tests/home-assistant.py",
      "tests/home-assistant.sh",
    ]
    for (const file of requiredFiles) {
      assert(existsSync(file), "Referenced verification file is missing: " + file)
    }

    const pkg = JSON.parse(readFileSync("package.json", "utf8"))
    for (const script of ["build", "test", "test:e2e"]) {
      assert(typeof pkg.scripts?.[script] === "string" && pkg.scripts[script].trim(), "Missing npm script: " + script)
    }

    console.log("Verified skill metadata, script syntax, and all referenced verification targets.")
  '
}

check_backend() {
  npm run build
  npm test
}

check_mobile() {
  npm run test:e2e -- --workers=2 --forbid-only
}

check_home_assistant() {
  sh tests/home-assistant.sh
}

check_docker_kit() {
  arch=${1:-}
  if [ -z "$arch" ]; then
    case "$(uname -m)" in
      x86_64|amd64) arch=amd64 ;;
      aarch64|arm64) arch=arm64 ;;
      *) printf 'Unsupported architecture: %s\n' "$(uname -m)" >&2; exit 1 ;;
    esac
  fi
  port=${DOCKER_KIT_PORT:-19182}
  name="OpenBabyBuddy-linux-$arch"
  work=$(mktemp -d)
  cleanup() {
    rm -rf "$work" "$ROOT/$name.tar.gz" "$ROOT/$name.tar.gz.sha256"
    docker image rm -f "openbabybuddy:kit-$arch" >/dev/null 2>&1 || true
  }
  trap cleanup EXIT
  sh scripts/docker-kit.sh "$arch"
  tar -xzf "$ROOT/$name.tar.gz" -C "$work"
  sh tests/docker-kit.sh "$work/$name" "$port"
}

check_shortcut() {
  if [ "$(uname -s)" != "Darwin" ]; then
    printf 'Skipping Apple Shortcut verification (requires macOS aea/aa tools).\n'
    return 0
  fi
  python3 scripts/shortcuts/verify.py
}

mode=${1:-}
case "$mode" in
  skill) check_skill ;;
  backend) check_backend ;;
  mobile) check_mobile ;;
  home-assistant) check_home_assistant ;;
  docker-kit) check_docker_kit "${2:-}" ;;
  shortcut) check_shortcut ;;
  all)
    check_skill
    check_backend
    check_mobile
    check_shortcut
    ;;
  *) usage ;;
esac

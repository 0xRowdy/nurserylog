#!/bin/sh
# Build on a workstation. The destination needs only Linux and Docker Engine.
set -eu
case "${1:-}" in amd64|arm64) arch=$1 ;; *) echo 'Usage: sh scripts/docker-kit.sh amd64|arm64' >&2; exit 2 ;; esac
cd "$(dirname "$0")/.."
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
name="OpenBabyBuddy-linux-$arch"
mkdir "$work/$name"
docker buildx build --platform "linux/$arch" --provenance=false \
  --tag "openbabybuddy:kit-$arch" --output "type=docker,dest=$work/$name/image.tar" .
printf '%s\n' "$arch" > "$work/$name/architecture"
cp deploy/install.sh LICENSE docs/home-assistant.md docs/notifications.md "$work/$name/"
cp docs/hosting.md "$work/$name/README.md"
COPYFILE_DISABLE=1 tar -czf "$work/$name.tar.gz" -C "$work" "$name"
mv "$work/$name.tar.gz" .
if command -v sha256sum >/dev/null; then
  sha256sum "$name.tar.gz" > "$name.tar.gz.sha256"
else
  shasum -a 256 "$name.tar.gz" > "$name.tar.gz.sha256"
fi
cat "$name.tar.gz.sha256"

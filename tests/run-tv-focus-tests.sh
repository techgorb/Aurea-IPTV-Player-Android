#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
kotlinc app/src/main/java/com/techgorb/iptv/nativeapp/data/TvFocusPolicy.kt tests/TvFocusPolicyTest.kt -include-runtime -d "$tmp/tv-focus.jar"
java -jar "$tmp/tv-focus.jar"

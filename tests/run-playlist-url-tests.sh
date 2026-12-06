#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
kotlinc "$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp/provider/PlaylistUrls.kt" \
  "$ROOT/tests/PlaylistUrlsTest.kt" -include-runtime -d "$TMP/playlist-url-tests.jar"
java -jar "$TMP/playlist-url-tests.jar"

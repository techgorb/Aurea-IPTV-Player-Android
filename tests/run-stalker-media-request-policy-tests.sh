#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
kotlinc \
  "$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp/provider/PlaylistUrls.kt" \
  "$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp/provider/StalkerMediaRequestPolicy.kt" \
  "$ROOT/tests/StalkerMediaRequestPolicyTest.kt" \
  -include-runtime -d "$TMP/stalker-media-policy.jar"
java -jar "$TMP/stalker-media-policy.jar"

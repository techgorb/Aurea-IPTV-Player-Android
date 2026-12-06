#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
kotlinc \
  "$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp/data/Models.kt" \
  "$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp/provider/PlaylistUrls.kt" \
  "$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp/provider/XtreamVodExtensionPolicy.kt" \
  "$ROOT/tests/XtreamVodExtensionPolicyTest.kt" \
  -include-runtime -d "$TMP/xtream-vod-extension.jar"
java -jar "$TMP/xtream-vod-extension.jar"

kotlinc \
  "$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp/data/Models.kt" \
  "$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp/provider/PlaylistUrls.kt" \
  "$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp/provider/XtreamVodExtensionPolicy.kt" \
  "$ROOT/tests/XtreamMediaLocationPolicyTest.kt" \
  -include-runtime -d "$TMP/xtream-media-location.jar"
java -jar "$TMP/xtream-media-location.jar"

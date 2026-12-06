#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
SRC="$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp"
kotlinc \
  "$SRC/data/Models.kt" \
  "$SRC/provider/ProviderUrlNormalizer.kt" \
  "$SRC/provider/PlaylistUrls.kt" \
  "$SRC/provider/XtreamM3uCompanion.kt" \
  "$ROOT/tests/XtreamM3uCompanionTest.kt" \
  -include-runtime -d "$TMP/xtream-m3u-companion.jar"
java -jar "$TMP/xtream-m3u-companion.jar"

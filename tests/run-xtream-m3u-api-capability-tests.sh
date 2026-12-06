#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
SRC="$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp"
kotlinc \
  "$ROOT/tests/companion-stubs/android/content/Context.kt" \
  "$SRC/data/Models.kt" \
  "$SRC/provider/ProviderUrlNormalizer.kt" \
  "$SRC/provider/PlaylistUrls.kt" \
  "$SRC/provider/XtreamM3uCompanion.kt" \
  "$SRC/provider/XtreamM3uApiCapability.kt" \
  "$ROOT/tests/companion-stubs/com/techgorb/iptv/nativeapp/provider/XtreamProvider.kt" \
  "$ROOT/tests/XtreamM3uApiCapabilityTest.kt" \
  -include-runtime -d "$TMP/xtream-m3u-capability.jar"
java -jar "$TMP/xtream-m3u-capability.jar"

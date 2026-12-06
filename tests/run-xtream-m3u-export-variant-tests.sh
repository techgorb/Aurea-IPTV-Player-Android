#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
kotlinc "$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp/provider/XtreamM3uExportVariants.kt" \
  "$ROOT/tests/XtreamM3uExportVariantsTest.kt" -include-runtime -d "$TMP/xtream-m3u-variants.jar"
java -jar "$TMP/xtream-m3u-variants.jar"

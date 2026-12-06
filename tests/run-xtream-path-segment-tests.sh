#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
kotlinc "$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp/provider/XtreamPathSegmentEncoder.kt" \
  "$ROOT/tests/XtreamPathSegmentEncoderTest.kt" -include-runtime -d "$TMP/xtream-path.jar"
java -jar "$TMP/xtream-path.jar"

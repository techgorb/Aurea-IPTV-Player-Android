#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
kotlinc "$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp/data/DownloadedSubtitleParser.kt" \
  "$ROOT/tests/DownloadedSubtitleParserTest.kt" -include-runtime -d "$TMP/subtitle-parser-tests.jar"
java -jar "$TMP/subtitle-parser-tests.jar"

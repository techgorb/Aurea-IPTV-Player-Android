#!/usr/bin/env bash
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
kotlinc "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/ui/EpisodePagePositions.kt" \
  "$HERE/tests/EpisodePagePositionsTest.kt" -include-runtime -d "$TMP/positions.jar"
java -jar "$TMP/positions.jar"

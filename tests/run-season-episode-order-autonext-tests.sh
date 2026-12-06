#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT
kotlinc \
  "$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp/ui/SeasonEpisodeOrder.kt" \
  "$ROOT/tests/SeasonEpisodeOrderAutoNextTest.kt" \
  -include-runtime -d "$TMP_DIR/season-episode-autonext-tests.jar"
java -jar "$TMP_DIR/season-episode-autonext-tests.jar"

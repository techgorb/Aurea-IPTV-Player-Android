#!/usr/bin/env bash
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
kotlinc "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/data/Models.kt" \
  "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/ui/SeasonEpisodeOrder.kt" \
  "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileEpisodeSortPolicy.kt" \
  "$HERE/tests/MobileEpisodeSortPolicyTest.kt" -include-runtime -d "$TMP/test.jar"
java -jar "$TMP/test.jar"

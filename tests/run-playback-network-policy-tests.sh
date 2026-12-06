#!/usr/bin/env bash
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
kotlinc "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/PlaybackNetworkPolicy.kt" \
  "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/PlaybackFormatPolicy.kt" \
  "$HERE/tests/PlaybackNetworkPolicyTest.kt" -include-runtime -d "$TMP/playback-policy.jar"
java -jar "$TMP/playback-policy.jar"

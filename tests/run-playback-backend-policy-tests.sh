#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
kotlinc \
  "$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp/provider/PlaylistUrls.kt" \
  "$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp/provider/PlaybackBackendPolicy.kt" \
  "$ROOT/tests/PlaybackBackendPolicyTest.kt" \
  -include-runtime -d "$TMP/playback-backend-policy.jar"
java -jar "$TMP/playback-backend-policy.jar"

kotlinc \
  "$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp/provider/ProviderMediaRedirectPolicy.kt" \
  "$ROOT/tests/ProviderMediaRedirectPolicyTest.kt" \
  -include-runtime -d "$TMP/provider-media-redirect-policy.jar"
java -jar "$TMP/provider-media-redirect-policy.jar"

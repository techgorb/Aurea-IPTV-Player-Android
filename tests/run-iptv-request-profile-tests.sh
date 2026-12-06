#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
kotlinc "$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp/provider/IptvRequestProfiles.kt" \
  "$ROOT/tests/IptvRequestProfilesTest.kt" -include-runtime -d "$TMP/iptv-request-profiles.jar"
java -jar "$TMP/iptv-request-profiles.jar"

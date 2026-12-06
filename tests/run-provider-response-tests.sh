#!/usr/bin/env bash
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
kotlinc "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/ProviderResponseGuard.kt" \
 "$HERE/tests/ProviderResponseGuardTest.kt" -include-runtime -d "$TMP/response-tests.jar"
java -jar "$TMP/response-tests.jar"

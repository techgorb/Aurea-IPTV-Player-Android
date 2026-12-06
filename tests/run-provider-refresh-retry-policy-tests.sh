#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
kotlinc \
  "$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp/provider/ProviderRefreshRetryPolicy.kt" \
  "$ROOT/tests/ProviderRefreshRetryPolicyTest.kt" \
  -include-runtime -d "$TMP/provider-refresh-tests.jar"
java -jar "$TMP/provider-refresh-tests.jar"

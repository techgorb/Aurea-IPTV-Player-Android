#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
kotlinc "$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp/provider/ProviderUrlNormalizer.kt" \
  "$ROOT/tests/ProviderUrlNormalizerTest.kt" -include-runtime -d "$TMP/provider-url-tests.jar"
java -jar "$TMP/provider-url-tests.jar"

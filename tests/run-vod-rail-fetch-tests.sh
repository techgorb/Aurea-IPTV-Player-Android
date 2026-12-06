#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
kotlinc "$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp/data/VodRailFetchPolicy.kt" \
  "$ROOT/tests/VodRailFetchPolicyTest.kt" -include-runtime -d "$TMP/rails.jar"
java -jar "$TMP/rails.jar"

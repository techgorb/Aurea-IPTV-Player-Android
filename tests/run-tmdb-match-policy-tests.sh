#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
kotlinc "$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp/data/TmdbMatchPolicy.kt" \
  "$ROOT/tests/TmdbMatchPolicyTest.kt" -include-runtime -d "$TMP/tmdb-policy-tests.jar"
java -jar "$TMP/tmdb-policy-tests.jar"

#!/usr/bin/env bash
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
kotlinc "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/usage/UsageLedger.kt" \
  "$HERE/tests/UsageLedgerTest.kt" -include-runtime -d "$OUT/usage-tests.jar"
java -jar "$OUT/usage-tests.jar"

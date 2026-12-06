#!/usr/bin/env bash
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)";trap 'rm -rf "$TMP"' EXIT
kotlinc "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/data/MacAddress.kt" \
 "$HERE/tests/MacAddressTest.kt" -include-runtime -d "$TMP/mac-test.jar"
java -jar "$TMP/mac-test.jar"

#!/usr/bin/env bash
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
kotlinc "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/ContentRedirectParser.kt" \
  "$HERE/tests/ContentRedirectParserSmoke.kt" -include-runtime -d "$TMP/redirect.jar"
java -jar "$TMP/redirect.jar"

#!/usr/bin/env bash
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)";trap 'rm -rf "$TMP"' EXIT
kotlinc "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/data/EpgProgram.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/EpgParser.kt" \
 "$HERE/tests/stalker/JsonStubs.kt" "$HERE/tests/EpgParserTest.kt" \
 -include-runtime -d "$TMP/epg.jar"
java -jar "$TMP/epg.jar"

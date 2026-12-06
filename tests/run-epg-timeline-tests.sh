#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="${TMPDIR:-/tmp}/iptv-epg-timeline-test.jar"
kotlinc \
  "$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp/data/EpgProgram.kt" \
  "$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp/data/EpgTimeline.kt" \
  "$ROOT/tests/EpgTimelineTest.kt" \
  -include-runtime -d "$OUT"
java -jar "$OUT"

#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
TEMP="$(mktemp -d)"
trap 'rm -rf "$TEMP"' EXIT
kotlinc "$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp/data/VodRailPriorityPolicy.kt" \
  "$ROOT/tests/VodRailPriorityPolicyTest.kt" -include-runtime -d "$TEMP/vod-priority.jar"
java -jar "$TEMP/vod-priority.jar"
python3 "$ROOT/tests/check-category-rails-rc1.py"
python3 "$ROOT/tests/check-all-vod-rails.py"
python3 "$ROOT/tests/check-priority-native-on-demand.py"

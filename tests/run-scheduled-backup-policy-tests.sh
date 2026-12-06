#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
kotlinc "$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp/data/ScheduledBackupPolicy.kt" \
  "$ROOT/tests/ScheduledBackupPolicyTest.kt" -include-runtime -d "$OUT/scheduled-backup.jar"
java -jar "$OUT/scheduled-backup.jar"

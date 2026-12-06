#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
kotlinc \
  "$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp/provider/ProgressiveResumePolicy.kt" \
  "$ROOT/tests/ProgressiveResumePolicyTest.kt" \
  -include-runtime -d "$OUT/progressive-resume-policy.jar"
java -jar "$OUT/progressive-resume-policy.jar"

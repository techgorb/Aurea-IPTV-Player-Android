#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
kotlinc \
  "$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp/data/DownloadUserAgentPolicy.kt" \
  "$ROOT/tests/DownloadUserAgentPolicyMain.kt" \
  -include-runtime -d "$TMP/download-user-agent-policy.jar"
java -jar "$TMP/download-user-agent-policy.jar"

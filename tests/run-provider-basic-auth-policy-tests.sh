#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
kotlinc \
  "$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp/provider/ProviderBasicAuthPolicy.kt" \
  "$ROOT/tests/ProviderBasicAuthPolicyTest.kt" \
  -include-runtime -d "$TMP/provider-basic-auth-policy.jar"
java -jar "$TMP/provider-basic-auth-policy.jar"

#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
out="$(mktemp -d)"; trap 'rm -rf "$out"' EXIT
kotlinc app/src/main/java/com/techgorb/iptv/nativeapp/data/VodPrefetchPolicy.kt tests/VodPrefetchPolicyTest.kt -include-runtime -d "$out/prefetch.jar"
java -jar "$out/prefetch.jar"

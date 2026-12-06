#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
out=$(mktemp -d); trap 'rm -rf "$out"' EXIT
kotlinc app/src/main/java/com/techgorb/iptv/nativeapp/data/VodPageTracker.kt tests/VodPageTrackerTest.kt -include-runtime -d "$out/vod-test.jar"
java -jar "$out/vod-test.jar"

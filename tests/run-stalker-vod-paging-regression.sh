#!/usr/bin/env bash
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
COROUTINES="$(dirname "$(readlink -f "$(command -v kotlinc)")")/../lib/kotlinx-coroutines-core-jvm.jar"
kotlinc -cp "$COROUTINES" "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/data/Models.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/StalkerProvider.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/PlaylistUrls.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/StalkerMediaRequestPolicy.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/ProviderAuthException.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/EpgParser.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/data/EpgProgram.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/StalkerVodQuery.kt" \
 "$HERE/tests/stalker/Network.kt" "$HERE/tests/stalker/JsonStubs.kt" \
 "$HERE/tests/StalkerVodPagingRegressionTest.kt" -include-runtime -d "$TMP/vod-paging-regression.jar"
java -cp "$TMP/vod-paging-regression.jar:$COROUTINES" StalkerVodPagingRegressionTestKt

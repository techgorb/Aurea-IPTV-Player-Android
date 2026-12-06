#!/usr/bin/env bash
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
COROUTINES="$(dirname "$(readlink -f "$(command -v kotlinc)")")/../lib/kotlinx-coroutines-core-jvm.jar"
# Compile both independent test mains together. Spawning a second Kotlin
# compiler daemon in the same shell was intermittently hanging after the first
# test, despite each test passing in isolation.
kotlinc -cp "$COROUTINES" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/data/Models.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/StalkerProvider.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/PlaylistUrls.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/StalkerMediaRequestPolicy.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/ProviderAuthException.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/EpgParser.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/data/EpgProgram.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/StalkerVodQuery.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/ui/EpisodePagePositions.kt" \
 "$HERE/tests/stalker/Network.kt" "$HERE/tests/stalker/JsonStubs.kt" \
 "$HERE/tests/StalkerEpisodePagingTest.kt" "$HERE/tests/EpisodePagePositionsTest.kt" \
 -include-runtime -d "$TMP/episodes.jar"
java -cp "$TMP/episodes.jar:$COROUTINES" StalkerEpisodePagingTestKt
java -cp "$TMP/episodes.jar:$COROUTINES" EpisodePagePositionsTestKt

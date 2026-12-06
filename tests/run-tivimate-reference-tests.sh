#!/usr/bin/env bash
# Compiles provider source once, then executes the Stalker search/episode/playback
# regressions together. This avoids repeated Kotlin compiler daemon startups.
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
LIB="$(dirname "$(readlink -f "$(command -v kotlinc)")")/../lib"
COR="$LIB/kotlinx-coroutines-core-jvm.jar"
SRC="$HERE/app/src/main/java/com/techgorb/iptv/nativeapp"
kotlinc -cp "$COR" \
  "$SRC/data/Models.kt" \
  "$SRC/provider/StalkerProvider.kt" \
   "$SRC/provider/PlaylistUrls.kt" \
   "$SRC/provider/StalkerMediaRequestPolicy.kt" \
  "$SRC/provider/ProviderAuthException.kt" \
  "$SRC/provider/EpgParser.kt" \
  "$SRC/data/EpgProgram.kt" \
  "$SRC/provider/StalkerVodQuery.kt" \
  "$SRC/ui/EpisodePagePositions.kt" \
  "$HERE/tests/stalker/Network.kt" \
  "$HERE/tests/stalker/JsonStubs.kt" \
  "$HERE/tests/StalkerEpisodePagingTest.kt" \
  "$HERE/tests/EpisodePagePositionsTest.kt" \
  "$HERE/tests/StalkerSearchPagingTest.kt" \
  "$HERE/tests/StalkerVodTest.kt" \
  -include-runtime -d "$TMP/tivimate-reference.jar"
java -cp "$TMP/tivimate-reference.jar:$COR" StalkerEpisodePagingTestKt
java -cp "$TMP/tivimate-reference.jar:$COR" EpisodePagePositionsTestKt
java -cp "$TMP/tivimate-reference.jar:$COR" StalkerSearchPagingTestKt
java -cp "$TMP/tivimate-reference.jar:$COR" StalkerVodTestKt

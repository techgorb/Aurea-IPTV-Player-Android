#!/usr/bin/env bash
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)";trap 'rm -rf "$TMP"' EXIT
COROUTINES="$(dirname "$(readlink -f "$(command -v kotlinc)")")/../lib/kotlinx-coroutines-core-jvm.jar"
kotlinc -cp "$COROUTINES" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/data/Models.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/data/VodPageTracker.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/data/StalkerDiscoveryConcurrencyPolicy.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/data/CatalogRepository.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/ProviderUrlNormalizer.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/PlaylistUrls.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/XtreamM3uCompanion.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/XtreamM3uApiCapability.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/StalkerProvider.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/StalkerMediaRequestPolicy.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/ProviderAuthException.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/EpgParser.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/data/EpgProgram.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/StalkerVodQuery.kt" \
 "$HERE/tests/companion-stubs/android/content/Context.kt" \
 "$HERE/tests/stalker/android/net/Uri.kt" "$HERE/tests/stalker/FakeTvDatabase.kt" "$HERE/tests/stalker/FakeOtherProviders.kt" \
 "$HERE/tests/stalker/Network.kt" "$HERE/tests/stalker/JsonStubs.kt" \
 "$HERE/tests/StalkerSecondaryMembershipTest.kt" -include-runtime -d "$TMP/secondary.jar"
java -cp "$TMP/secondary.jar:$COROUTINES" StalkerSecondaryMembershipTestKt

#!/usr/bin/env bash
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)";trap 'rm -rf "$TMP"' EXIT
KOTLIN_LIB="$(dirname "$(readlink -f "$(which kotlinc)")")/../lib"
COROUTINES="$KOTLIN_LIB/kotlinx-coroutines-core-jvm.jar"
kotlinc -nowarn -cp "$COROUTINES" \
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
 "$HERE/tests/StalkerUserDiagnosticMixedTest.kt" -include-runtime -d "$TMP/userdiagnostic.jar"
java -cp "$TMP/userdiagnostic.jar:$COROUTINES" StalkerUserDiagnosticMixedTestKt

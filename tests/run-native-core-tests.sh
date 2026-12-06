#!/usr/bin/env bash
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)";trap 'rm -rf "$TMP"' EXIT
kotlinc "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/data/Models.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/M3uProvider.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/M3uResponsePolicy.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/IptvRequestProfiles.kt" \
 "$HERE/tests/android-stubs/android/os/Build.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/PlaylistUrls.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/PlaylistTextReader.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/data/DownloadRateEstimator.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/StableM3uIdentity.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/XtreamM3uExportVariants.kt" \
 "$HERE/tests/stalker/JsonStubs.kt" \
 "$HERE/tests/com/techgorb/iptv/nativeapp/provider/Network.kt" "$HERE/tests/NativeCoreTest.kt" \
 -include-runtime -d "$TMP/test.jar"
java -jar "$TMP/test.jar"

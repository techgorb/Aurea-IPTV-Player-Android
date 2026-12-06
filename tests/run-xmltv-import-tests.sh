#!/usr/bin/env bash
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)";trap 'rm -rf "$TMP"' EXIT
KOTLIN_LIB="$(dirname "$(readlink -f "$(command -v kotlinc)")")/../lib"
kotlinc -cp "$KOTLIN_LIB/kotlinx-coroutines-core-jvm.jar" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/data/Models.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/data/EpgProgram.kt" \
 "$HERE/app/src/main/java/com/techgorb/iptv/nativeapp/provider/XmltvImporter.kt" \
 "$HERE/tests/xmltv/AndroidXml.kt" "$HERE/tests/xmltv/TestPullParser.kt" \
 "$HERE/tests/xmltv/Fakes.kt" "$HERE/tests/xmltv/FakeDb.kt" \
 "$HERE/tests/XmltvImporterTest.kt" -include-runtime -d "$TMP/xmltv.jar"
java -cp "$TMP/xmltv.jar:$KOTLIN_LIB/kotlinx-coroutines-core-jvm.jar" XmltvImporterTestKt

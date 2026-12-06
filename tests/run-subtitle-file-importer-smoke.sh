#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
kotlinc \
  "$ROOT/tests/android-stubs/android/net/Uri.kt" \
  "$ROOT/tests/android-stubs/android/database/Cursor.kt" \
  "$ROOT/tests/android-stubs/android/content/ContentResolver.kt" \
  "$ROOT/tests/android-stubs/android/content/Context.kt" \
  "$ROOT/tests/android-stubs/android/provider/OpenableColumns.kt" \
  "$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp/data/DownloadedSubtitleParser.kt" \
  "$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp/data/SubtitleFileImporter.kt" \
  "$ROOT/tests/SubtitleFileImporterTest.kt" \
  -include-runtime -d "$TMP/subtitle-importer-tests.jar"
java -jar "$TMP/subtitle-importer-tests.jar"

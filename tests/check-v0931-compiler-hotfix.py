from pathlib import Path
root = Path(__file__).resolve().parents[1]
client = (root / 'app/src/main/java/com/techgorb/iptv/nativeapp/data/OpenSubtitlesClient.kt').read_text()
player = (root / 'app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobilePlayerActivity.kt').read_text()
builder = (root / 'BUILD-IPTV-PLAYER-WINDOWS.bat').read_text()
gradle = (root / 'app/build.gradle.kts').read_text()
checks = {
    'OpenSubtitles search uses the safe API redirect executor': 'executeApiSafely(request).use { response ->' in client,
    'OpenSubtitles query uses sorted canonical lowercase parameters': 'sortedMapOf("languages" to normalizedLanguage, "query" to normalizedQuery)' in client,
    'Subtitle sync uses the themed plus/minus action sheet': 'showSubtitleSyncFloater()' in player and 'PlayerActionSheet.Item("−500 ms"' in player and 'PlayerActionSheet.Item("+500 ms"' in player and 'PlayerActionSheet.Item("Reset to default"' in player,
    'Windows builder identifies current 0.10.86 package': 'title AUREA IPTV Player - Phone Alpha 0.10.86 APK Builder' in builder,
    'Windows build banner identifies current 0.10.86 package': 'IPTV PLAYER - PHONE ALPHA 0.10.86 - CLEAN DEBUG APK BUILD' in builder,
    'Android versionName identifies current 0.10.86 package': 'versionName = "0.10.86"' in gradle,
}
for label, ok in checks.items():
    print(('PASS' if ok else 'FAIL') + ': ' + label)
if not all(checks.values()):
    raise SystemExit(1)

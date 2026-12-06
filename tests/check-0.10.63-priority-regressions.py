from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"
client = (SRC / "data/OpenSubtitlesClient.kt").read_text()
parser = (SRC / "data/DownloadedSubtitleParser.kt").read_text()
subtitle_memory = (SRC / "data/SubtitleMemory.kt").read_text()
player = (SRC / "ui/MobilePlayerActivity.kt").read_text()
navigation = (SRC / "ui/MobileNavigation.kt").read_text()
provider = (SRC / "provider/M3uProvider.kt").read_text()
network = (SRC / "provider/Network.kt").read_text()
m3u_variants = (SRC / "provider/XtreamM3uExportVariants.kt").read_text()
gradle = (ROOT / "app/build.gradle.kts").read_text()
preflight = (ROOT / "scripts/check-phone-regressions.ps1").read_text()
checks = {
    "release identity 0.10.86 / 181": 'versionName = "0.10.86"' in gradle and 'versionCode = 181' in gradle,
    "OpenSubtitles search stays API-key-only on the standard API host": 'https://api.opensubtitles.com/api/v1/subtitles?$queryString' in client and 'Do not trigger account login' in client,
    "OpenSubtitles download uses API key and only conditionally logs in when account credentials exist": 'val session = if (hasAccountCredentials(context)) getLoginSession(context) else null' in client and 'url("https://$apiHost/api/v1/download")' in client,
    "Downloaded subtitle parser and sync-offset lifecycle are regex-free": 'Regex(' not in parser and 'Pattern.compile' not in parser and 'Regex(' not in subtitle_memory,
    "OpenSubtitles download recognition and diagnostics do not compile regex": 'Regex(' not in client and 'SubtitleFileImporter.importBytes(context, bytes' in client and 'fun detectFormat(' in parser,
    "Episode-number parsing no longer invokes regex while subtitle search is prepared": 'Regex(' not in player[player.index('private fun episodeNumbersFromTitle'):player.index('/** OpenSubtitles search uses the common player sheet for both playback engines. */')],
    "Subtitle formats include SRT VTT ASS MicroDVD MPL2 and SAMI scanners": all(token in parser for token in ['parseTimingLine', 'parseAss(', 'parseMicroDvd(', 'parseMpl2(', 'parseSami(', 'fun detectFormat(']),
    "Mini-player X stops foreground playback service and releases player": 'PlaybackKeepAliveService.stop(activity)' in navigation and 'PlayerBackgroundRuntime.dismissMiniPlayer()' not in navigation,
    "Mini-player artwork/title touch opens full player": 'contentDescription = "Open full player"' in navigation and navigation.count('setOnClickListener { openCurrentPlayer() }') >= 4,
    "M3U importer tests original, fetch-like and alternate export profiles with a bounded retry budget": 'val candidates = (listOf(request.url) + getPhpExportVariants(request.url)).distinct()' in provider and 'attempts >= 8' in provider and 'BROWSER_USER_AGENT' in provider,
    "get.php variant parser preserves raw credentials/signatures and avoids URI parser": "XtreamM3uExportVariants.candidates(url)" in provider and "substringAfterLast('/')" in m3u_variants and "password" in m3u_variants and "take(6)" in m3u_variants,
    "credential-bearing get.php variant helper has an executable JVM test in CI": (ROOT / "tests/XtreamM3uExportVariantsTest.kt").exists() and "run-xtream-m3u-export-variant-tests.sh" in (ROOT / ".github/workflows/android-phone-build.yml").read_text(),
    "M3U transport distinguishes login HTML and single TS stream from playlist export": "HTML/login page" in network and "single MPEG-TS media stream" in network and 'message.contains("single MPEG-TS media stream"' in provider,
    "Windows preflight enforces new mini-player stop/tap semantics": "PlaybackKeepAliveService\\.stop\\(activity\\)" in preflight and 'Mini-player X must stop playback' in preflight,
}
failed = [name for name, ok in checks.items() if not ok]
for name, ok in checks.items():
    print(("PASS" if ok else "FAIL") + ": " + name)
print(f"RESULT: {len(checks)-len(failed)}/{len(checks)} contracts passed")
if failed:
    raise SystemExit(1)

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"
gradle = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
mobile = (SRC / "ui/MobilePlayerActivity.kt").read_text(encoding="utf-8")
tv = (SRC / "ui/PlayerActivity.kt").read_text(encoding="utf-8")
client = (SRC / "data/OpenSubtitlesClient.kt").read_text(encoding="utf-8")
parser = (SRC / "data/DownloadedSubtitleParser.kt").read_text(encoding="utf-8")
importer = (SRC / "data/SubtitleFileImporter.kt").read_text(encoding="utf-8")
factory = (SRC / "provider/IptvPlaybackFactory.kt").read_text(encoding="utf-8")
format_policy = (SRC / "provider/PlaybackFormatPolicy.kt").read_text(encoding="utf-8")
network_policy = (SRC / "provider/PlaybackNetworkPolicy.kt").read_text(encoding="utf-8")
workflow = (ROOT / ".github/workflows/android-phone-build.yml").read_text(encoding="utf-8")
windows = (ROOT / "scripts/check-phone-regressions.ps1").read_text(encoding="ascii")

checks = {
    "candidate identity is 0.10.86 / code 181": 'versionName = "0.10.86"' in gradle and "versionCode = 181" in gradle,
    "OpenSubtitles search remains identical to the legacy API-key-only flow": 'https://api.opensubtitles.com/api/v1/subtitles?$queryString' in client and "Do not trigger account login" in client,
    "OpenSubtitles signed file response and local file picker share one importer": "SubtitleFileImporter.importBytes(context, bytes" in client and "SubtitleFileImporter.importUri" in mobile,
    "phone subtitle file picker uses the Android document picker": "ActivityResultContracts.OpenDocument()" in mobile and 'subtitleFilePicker.launch(arrayOf("*/*"))' in mobile,
    "phone subtitle picker preserves the selected title across document picker return": "pendingLocalSubtitleTarget" in mobile and "playingSource?.id != sourceId" in mobile and "playingEntry?.uid != itemUid" in mobile,
    "phone subtitle activation waits for RESUMED after Android's document picker": "lifecycle.whenResumed" in mobile and "import androidx.lifecycle.whenResumed" in mobile,
    "local subtitle import saves under title identity and activates independent overlay": "SubtitleMemory.save" in mobile and "enableDownloadedSubtitle(imported.file)" in mobile and "DownloadedSubtitleOverlay" in mobile,
    "TV subtitle picker accepts all document providers": 'subtitlePicker.launch(arrayOf("*/*"))' in tv,
    "subtitle importer accepts common text subtitle extensions and ZIP payloads": all(x in importer for x in ['"srt"', '"vtt"', '"ass"', '"ssa"', '"ttml"', '"dfxp"', '"smi"', '"sami"', '"sbv"', '"subviewer"', '"mpl2"', '"sub"', '"lrc"', 'ZipInputStream', "importUri", "importBytes"]),
    "subtitle importer uses bounded file and archive sizes": "MAX_PICKED_BYTES" in importer and "MAX_TEXT_BYTES" in importer and "MAX_ARCHIVE_EXPANSION" in importer and "MAX_ARCHIVE_ENTRIES" in importer,
    "subtitle parser is regex-free on Android": "Regex(" not in parser and "Pattern.compile" not in parser,
    "subtitle parser covers SRT, VTT, ASS, MicroDVD, MPL2, SAMI, TTML, SBV/SubViewer and LRC": all(x in parser for x in ["parseTimingLine", "parseAss(", "parseMicroDvd(", "parseMpl2(", "parseSami(", "parseTtml(", "parseCommaTimed(", "parseLrc("] ),
    "subtitle parser handles UTF-8 and UTF-16 plus legacy charset fallback": all(x in parser for x in ["UTF_8", "UTF_16LE", "UTF_16BE", "ISO_8859_1"]),
    "Media3 RTSP module is pinned to the same version as all other Media3 modules": 'implementation("androidx.media3:media3-exoplayer-rtsp:1.5.1")' in gradle,
    "decoder fallback stays enabled and optional extension renderer loading stays enabled": ".setEnableDecoderFallback(true)" in factory and "EXTENSION_RENDERER_MODE_ON" in factory,
    "decoder retry respects global Hardware/Software/Auto choice and uses software-first for unsupported-setting failures": '"default" -> if (unsupportedSetting) "software_first" else "hardware_first"' in (SRC / "ui/PlaybackRecoveryManager.kt").read_text() and '"hardware_first" -> "software_first"' in (SRC / "ui/PlaybackRecoveryManager.kt").read_text() and "available.sortedBy" in factory,
    "format policy adds MIME hints for TS, MKV, MP4, WebM, FLV, HLS, DASH and SmoothStreaming": all(x in format_policy for x in ['"ts", "m2ts", "mts", "m2t"', '"mkv"', '"mp4", "m4v", "f4v"', '"webm"', '"flv"', '"m3u8"', '"mpd"', '"application/vnd.ms-sstr+xml"']),
    "RTSP stays out of generic HTTP/segmented-download scheme policy": '"rtsp"' not in network_policy and "rtsp" in format_policy,
    "container/decoder JVM regression tests run in CI": "run-playback-network-policy-tests.sh" in workflow and "run-downloaded-subtitle-parser-tests.sh" in workflow,
    "shared phone/OpenSubtitles importer has an executable Kotlin/JVM test in CI": "run-subtitle-file-importer-smoke.sh" in workflow and (ROOT / "tests/run-subtitle-file-importer-smoke.sh").exists(),
    "new subtitle, local picker and decoder requirements are guarded in Windows preflight": "SubtitleFileImporter" in windows and "OpenDocument" in windows and "media3-exoplayer-rtsp" in windows,
}

failed = [name for name, passed in checks.items() if not passed]
for name, passed in checks.items():
    print(("PASS" if passed else "FAIL") + ": " + name)
print(f"RESULT: {len(checks)-len(failed)}/{len(checks)} contracts passed")
if failed:
    raise SystemExit(1)

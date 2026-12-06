from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"
client = (SRC / "data/OpenSubtitlesClient.kt").read_text()
factory = (SRC / "provider/IptvPlaybackFactory.kt").read_text()
recovery = (SRC / "ui/PlaybackRecoveryManager.kt").read_text()
player = (SRC / "ui/MobilePlayerActivity.kt").read_text()
gradle = (ROOT / "app/build.gradle.kts").read_text()
windows_gate = (ROOT / "scripts/check-phone-regressions.ps1").read_text(encoding="ascii")
checks = {
    "release identity 0.10.86 / 181": 'versionName = "0.10.86"' in gradle and 'versionCode = 181' in gradle,
    "OpenSubtitles legacy User-Agent unchanged": 'USER_AGENT = "PresyzIPTVPlayer v1.1"' in client,
    "subtitle parser and download-format detection avoid Android regex compilation": 'Regex(' not in client and 'Regex(' not in (SRC / "data/DownloadedSubtitleParser.kt").read_text() and 'fun detectFormat(' in (SRC / "data/DownloadedSubtitleParser.kt").read_text() and 'SubtitleFileImporter.importBytes(context, bytes' in client,
    "subtitle search matches legacy anonymous API-key-only standard-host flow": 'https://api.opensubtitles.com/api/v1/subtitles?$queryString' in client and 'Do not trigger account login' in client,
    "account login and VIP base_url are reserved for download-link request": 'val session = if (hasAccountCredentials(context)) getLoginSession(context) else null' in client and 'url("https://$apiHost/api/v1/download")' in client and 'session?.let { requestBuilder.header("Authorization", "Bearer ${it.token}") }' in client,
    "API error includes operation, host/path and request ID": 'response.request.url.encodedPath' in client and 'responseRequestId(response)' in client,
    "subtitle file GET uses bounded safe retry and endpoint details": 'fetchSubtitleFile(link)' in client and 'response.code in setOf(408, 429, 500, 502, 503, 504)' in client and 'Subtitle file fetch failed (HTTP' in client,
    "quota-consuming POST /download is not retried": 'The signed file GET is safe to retry; the quota-consuming POST /download is not repeated.' in client,
    "search GET is retried on transient HTTP failures": 'executeSearchGetWithRetry(request)' in client and 'private fun executeSearchGetWithRetry' in client and '408, 429, 500, 502, 503, 504' in client,
    "diagnostics redact URL and credential material": 'safeDiagnosticMessage(error)' in player and 'https://api.opensubtitles.com' in client and '[redacted]' in client,
    "search and download failures are separately recorded with safe stack frames": 'SUBTITLE_SEARCH_FAILED' in player and 'SUBTITLE_DOWNLOAD_FAILED' in player and 'safeDiagnosticTrace(error)' in player and 'fun safeDiagnosticTrace(error: Throwable)' in client,
    "decoder fallback respects the global policy and software-fast-paths unsupported settings": '"default" -> if (unsupportedSetting) "software_first" else "hardware_first"' in recovery and '"hardware_first" -> "software_first"' in recovery,
    "decoder modes sort but never filter candidate codec classes": 'available.sortedBy' in factory and 'available.filter { it.softwareOnly' not in factory,
    "hardware-first demotes named Google software codecs while retaining all fallback candidates": 'isKnownSoftwareCodec(codecName)' in factory and 'if (softwareOnly || isKnownSoftwareCodec(codecName)) return 3' in factory and 'available.sortedBy { info -> hardwareDecoderRank' in factory and 'available.filter { it.softwareOnly' not in factory,
    "one-shot decoder mode pending marker is consumed": 'decoder_mode_pending_$sourceId' in factory and 'remove(decoderModePendingKey)' in factory,
    "stale legacy software-only preference is cleared": 'remove("prefer_software_decoder_$sourceId")' in factory,
    "video codec and input format are logged": 'VIDEO_DECODER_INITIALIZED' in recovery and 'VIDEO_INPUT_FORMAT_CHANGED' in recovery,
    "successful fallback is verified by an actual first frame": 'DECODER_ALTERNATE_FALLBACK_CONFIRMED' in recovery and 'onRenderedFirstFrame' in recovery,
    "stable playback clears temporary decoder mode": 'remove("decoder_mode_${source.id}")' in recovery,
    "Windows PowerShell preflight checks the new decoder ordering": r'unsupportedSetting\) "software_first"' in windows_gate and '"hardware_first" -> "software_first"' in windows_gate and r'available\.sortedBy' in windows_gate and r'available\.filter' in windows_gate,
    "Windows PowerShell preflight checks legacy public search and authenticated download": r'api\.opensubtitles\.com/api/v1/subtitles' in windows_gate and r'apiHost/api/v1/download' in windows_gate and r'responseRequestId\(response\)' in windows_gate and r'fetchSubtitleFile\(link\)' in windows_gate,
}
for label, passed in checks.items():
    print(("PASS" if passed else "FAIL") + ": " + label)
if not all(checks.values()):
    raise SystemExit(1)

#!/usr/bin/env python3
"""Regression checks for AUREA-owned, provider-redirect-aware VOD downloads.

The reference PCAP is intentionally not parsed here: it contains private provider
URLs and credentials. The analysis report stores only sanitized protocol facts.
"""
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"

def read(path: str) -> str:
    return (SRC / path).read_text(encoding="utf-8")

worker = read("data/OfflineDownloadWorker.kt")
download_agent = read("data/DownloadUserAgentPolicy.kt")
network = read("provider/Network.kt")
manager = read("data/OfflineDownloadManager.kt")
repo = read("data/CatalogRepository.kt")
xtream = read("provider/XtreamProvider.kt")
movie_ui = read("ui/MobileVodDetailsActivity.kt")
series_ui = read("ui/MobileSeriesActivity.kt")
source_ui = read("ui/SourceManagerActivity.kt")
mobile_source_ui = read("ui/MobileSourceManagerActivity.kt")
windows_preflight = (ROOT / "scripts/check-offline-media-downloads.ps1").read_text(encoding="ascii")
gradle = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")

checks = {
    "release identity is 0.10.86 / code 181": 'versionName = "0.10.86"' in gradle and "versionCode = 181" in gradle,
    "all provider routes use AUREA's own default identity unless a source or user override is present": 'DEFAULT_AUREA_USER_AGENT = "AUREA IPTV Player"' in download_agent and 'else -> Selection(safeDefault, "app_default")' in download_agent and 'DownloadUserAgentPolicy.apply(requestHeaders, downloadProfile)' in worker and 'TiviMate/5.3.3' not in download_agent,
    "progressive VOD downloads request identity encoding and preserve safe range headers across CDN redirects": 'requestHeaders["Accept-Encoding"] = "identity"' in worker and '"range", "if-range"' in network and '"icy-metadata"' in network,
    "download diagnostics identify the AUREA app default or explicit source/user-selected request profile": 'app_default' in download_agent and 'userAgentMode=$downloadAgentMode' in worker,
    "download has an independent per-source user-agent preference": 'download_user_agent_${source.id}' in worker and 'DownloadUserAgentPolicy.select' in worker,
    "explicit custom or match-player choice overrides source User-Agent and is reapplied on retry": 'requested == MATCH_PLAYER_DOWNLOAD_AGENT' in download_agent and 'requestedAgent != null' in download_agent and worker.count('DownloadUserAgentPolicy.apply(requestHeaders, downloadProfile)') == 2,
    "user may match player UA or configure a download UA": 'MATCH_PLAYER_DOWNLOAD_AGENT' in download_agent and 'Custom download user agent' in source_ui,
    "default profile label accurately identifies the AUREA-owned media flow": 'AUREA media profile (default)' in mobile_source_ui,
    "phone source manager exposes the download profile options": 'Download connection options' in mobile_source_ui and 'configureDownloadNetwork(source)' in mobile_source_ui and 'download_user_agent_${source.id}' in mobile_source_ui,
    "download forces identity transfer encoding": 'requestHeaders["Accept-Encoding"] = "identity"' in worker,
    "format probe starts from provider URL and retries only after authoritative extension lookup": bool(__import__('re').search(r'Network\.inspectDownloadStream\(\s*parsed\.url, requestHeaders', worker)) and 'xtreamProvider.refreshMediaLocation(item, forceServerRefresh = true)' in worker,
    "404 repair persists and verifies a changed extension before retry": 'db.putMedia(listOf(refreshed))' in worker and 'db.mediaById(sourceId, kind, itemUid)' in worker and 'val originalProbeUrl = parsed.url' in worker and 'shouldRetryXtream(originalProbeUrl, parsed.url)' in worker and 'if (!retryAllowed)' in worker and 'val refreshed = item.copy(extension = refreshedLocation.extension)' in worker and 'runCatching { db.putMedia(listOf(refreshed)) }' not in worker,
    "progressive transfer starts again from provider URL and follows redirect": 'Network.downloadToFile(\n                            parsed.url, requestHeaders' in worker,
    "progressive transfer does not bypass provider redirect with inspected CDN URL": 'Network.downloadToFile(\n                        probe.finalUrl, probe.effectiveHeaders' not in worker,
    "redirect helper keeps only safe headers cross-origin": 'val safe = setOf(' in network and '"user-agent"' in network and '"accept-encoding", "icy-metadata", "range", "if-range"' in network,
    "authorization and cookies remain excluded from cross-origin headers": 'Do not forward credentials, cookies, origin or referrer' in network,
    "HTTP downgrade policy remains enforced": 'isAllowedScheme' in network and 'isAllowedScheme' in read("provider/PlaybackNetworkPolicy.kt"),
    "provider URLs are not included in diagnostics": 'urlPresent=true' in worker and 'DownloadDebugLog.record(applicationContext, \"STREAM_RESOLVED\", \"resolvedUrl=' not in worker,
    "movies enqueue the internal WorkManager download": 'OfflineDownloadManager.enqueue(this@MobileVodDetailsActivity, item)' in movie_ui,
    "series episodes enqueue the same internal WorkManager download": 'OfflineDownloadManager.enqueue(this@MobileSeriesActivity, episode' in series_ui,
    "movie and episode resolvers remain shared across provider types": 'CatalogRepository(db).resolve(source, item)' in worker and 'SourceMediaResolver.resolve(db.applicationContext(), source, item)' in repo,
    "Xtream episodes use the series media endpoint": 'Kind.SERIES -> "series"' in xtream,
    "download labels make in-app handling explicit": 'Download in AUREA' in movie_ui and 'Download episode in AUREA' in series_ui,
    "download worker retains WorkManager queue and app storage pipeline": 'OneTimeWorkRequestBuilder<OfflineDownloadWorker>()' in manager and 'downloadsDirectory(applicationContext)' in worker,
    "Windows offline-download preflight verifies the captured profile and provider redirect": 'DownloadUserAgentPolicy' in windows_preflight and 'Network\\.downloadToFile' in windows_preflight and 'Accept-Encoding' in windows_preflight and 'usesXtreamApi' in windows_preflight and 'SourceType\\.XTREAM' not in windows_preflight,
}
failed=[]
for label, ok in checks.items():
    print(("PASS" if ok else "FAIL") + ": " + label)
    if not ok: failed.append(label)
if failed:
    raise SystemExit("PCAP direct-download contract failed: " + "; ".join(failed))
print(f"PASS: {len(checks)} reference-capture-informed internal-download checks")

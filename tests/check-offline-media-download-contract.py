#!/usr/bin/env python3
"""Structural regression contract for cross-provider offline downloads.

This validates wiring and safety invariants, not Android type compilation or a real provider transfer.
"""
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"

def read(relative: str) -> str:
    return (SRC / relative).read_text()

gradle = (ROOT / "app/build.gradle.kts").read_text()
assert 'versionCode = 181' in gradle and 'versionName = "0.10.86"' in gradle
for module in (
    "media3-exoplayer-hls", "media3-exoplayer-dash", "media3-exoplayer-smoothstreaming",
    "media3-datasource-okhttp", "media3-database",
):
    assert f'androidx.media3:{module}:1.5.1' in gradle, module

downloader = read("data/SegmentedMediaDownloader.kt")
worker = read("data/OfflineDownloadWorker.kt")
download_agent = read("data/DownloadUserAgentPolicy.kt")
cache = read("data/OfflineMediaCache.kt")
store = read("data/OfflineContentStore.kt")
manager = read("data/OfflineDownloadManager.kt")
factory = read("provider/IptvPlaybackFactory.kt")
player = read("ui/MobilePlayerActivity.kt")
network = read("provider/Network.kt")

# All providers share format selection after their provider-specific URL resolution.
assert "CatalogRepository(db).resolve(source, item)" in worker
assert "Network.inspectDownloadStream" in worker
assert "SegmentedMediaDownloader.plan" in worker
assert "SegmentedMediaDownloader.download" in worker
assert "canFallbackToMedia3" in worker
assert 'user_agent_${source.id}' in worker
assert 'DEFAULT_AUREA_USER_AGENT = \"AUREA IPTV Player\"' in download_agent
assert 'TiviMate/5.3.3' not in download_agent
assert 'VLC/3.0.20 LibVLC/3.0.20' not in download_agent
assert 'val usesXtreamApi = xtreamSource != null' in worker
assert 'DownloadUserAgentPolicy.select' in worker
assert worker.count('DownloadUserAgentPolicy.apply(requestHeaders, downloadProfile)') == 2
assert "when (source.type)" not in worker
for fmt in ("PROGRESSIVE", "HLS", "DASH", "SMOOTH_STREAMING"):
    assert f"OfflineStreamFormat.{fmt}" in downloader

# Media3's native downloader can create the right downloader for each MIME format.
for marker in ("DefaultDownloaderFactory", "DownloadRequest.Builder", "Downloader.ProgressListener",
               "CacheDataSource.Factory", "setCacheKeyFactory", "setHttpRequestHeaders", "OkHttpDataSource.Factory"):
    assert marker in downloader, marker
assert "rejectUnsupportedHlsProtection" in downloader
assert "validateFiniteHlsVod" in downloader and "HlsPlaylistParser" in downloader
assert "mediaPlaylistUrls" in downloader and "hasEndTag" in downloader
assert "PLAYLIST_TYPE_EVENT" in downloader and "PLAYLIST_TYPE_VOD" in downloader
assert "root.sessionKeyDrmInitData.isNotEmpty()" in downloader
assert "mimeSaysHls = mime.contains(\"mpegurl\")" in downloader
assert "validateFiniteDashVod" in downloader and "loadManifestText" in downloader
assert "validateFiniteSmoothVod" in downloader
assert "CONTENTPROTECTION" in downloader
assert "live/dynamic presentation" in downloader
assert "safeCrossOriginHeaders" in downloader
assert "isAllowedScheme(requestUrl.scheme, allowInsecureHttp)" in downloader
assert "followRedirects && allowInsecureHttp" in downloader
assert "isAllowedScheme(uri.scheme, allowInsecureHttp)" in downloader
assert "MAX_DOWNLOAD_BYTES" in downloader and "sizeExceeded" in downloader
assert "OfflineStorageBudget.checkDuringTransfer" in downloader
assert "invokeOnCompletion" in downloader and "downloaderRef.get()?.cancel()" in downloader
assert "cache.keys" in downloader and "cache.getCachedSpans" in downloader

# Direct progressive Range download automatically falls back to Media3 progressive cache download.
assert "downloadToFile(" in worker
assert "PROGRESSIVE_FALLBACK" in worker and "progressive_media3_fallback" in worker
assert "DOWNLOAD_FORMAT_DETECTED" in worker and "DOWNLOAD_SUCCEEDED" in worker
assert "HTTP 401" in worker and "HTTP 403" in worker and "20 GB" in worker

# Persistent private cache, hashed URLs, encryption at rest, and offline-only playback.
assert "SimpleCache" in cache and "NoOpCacheEvictor" in cache and "StandaloneDatabaseProvider" in cache
assert "sha256(identity)" in cache and "iptv-offline:" in cache
assert 'storageState(context, it) == StorageState.AVAILABLE' in store and 'OfflineMediaCache.cachedBytesStrict(context, row.cacheId)' in store
assert 'fun indexedRecords(context: Context)' in store and 'fun unavailableRecords(context: Context)' in store
assert 'saved library entries' in read('ui/DownloadsActivity.kt') and 'Offline downloads need attention' in read('ui/MobileHomeActivity.kt')
assert "encryptedPlaybackInfo" in store and "OfflineMediaCache.remove" in store
assert "CredentialVault.encrypt" in downloader and "CredentialVault.decrypt" in downloader
assert "PlaceholderDataSource.FACTORY" in factory
assert "setUpstreamDataSourceFactory(PlaceholderDataSource.FACTORY)" in factory
assert "SegmentedMediaDownloader.decryptPlaybackInfo" in player and "offlineCacheId" in player

# Resume/pause/cancel retain cache when paused and remove it when explicitly cancelled.
assert "stableCacheId" in manager
assert "fun pause" in manager and "fun resume" in manager and "fun cancel" in manager
assert "partialFile.delete()" in worker
assert "OfflineMediaCache.remove" in manager

# Direct file extension is based on the final redirected URL rather than a missing local variable.
assert "val path = response.request.url.encodedPath.lowercase()" in network
assert "path.substringAfterLast" in network

# DRM protection is not bypassed and unsafe HTTP/redirects remain restricted.
assert "declares DRM/content protection" in downloader
assert "Offline DRM licensing is not configured" in downloader
assert "URL REDACTED" in read("data/DownloadDebugLog.kt")

print("PASS: all-source format dispatch; progressive direct-to-Media3 fallback; HLS/DASH/SmoothStreaming downloaders; source User-Agent; resumable hashed cache; encrypted offline metadata; cache-only playback; pause/resume/cancel; redirect and scheme policy; DRM refusal")
print("NOT VERIFIED: Android Kotlin type compilation, APK assembly, provider downloads, adaptive stream playback or Samsung device behaviour")

# PCAP-referenced direct-file flow: the AUREA worker makes the provider request,
# follows its redirect itself, and saves bytes through AUREA's private download store.
assert 'DEFAULT_AUREA_USER_AGENT = "AUREA IPTV Player"' in download_agent and 'TiviMate/5.3.3' not in download_agent
assert 'requestHeaders["Accept-Encoding"] = "identity"' in worker
assert 'Network.downloadToFile(\n                            parsed.url, requestHeaders' in worker
assert 'Network.downloadToFile(\n                        probe.finalUrl, probe.effectiveHeaders' not in worker
assert '"accept-encoding", "icy-metadata", "range", "if-range"' in network
assert 'download_user_agent_${source.id}' in worker
assert 'db.putMedia(listOf(refreshed))' in worker and 'db.mediaById(sourceId, kind, itemUid)' in worker and 'STALKER_DOWNLOAD_LINK_REFRESHED' in worker
assert 'shouldRetryXtream(originalProbeUrl, parsed.url)' in worker
assert 'shouldRetryStalker(originalProbeUrl, parsed.url, originalProbeHeaders, parsed.headers)' in worker
assert 'if (!retryAllowed)' in worker
assert 'runCatching { db.putMedia(listOf(refreshed)) }' not in worker
assert 'MATCH_PLAYER_DOWNLOAD_AGENT' in download_agent
assert 'DOWNLOAD_REQUEST_PROFILE' in worker
assert 'Download in AUREA' in read('ui/MobileVodDetailsActivity.kt')
assert 'Download episode in AUREA' in read('ui/MobileSeriesActivity.kt')

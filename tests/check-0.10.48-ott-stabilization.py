#!/usr/bin/env python3
"""Regression contracts for the 0.10.68 OTT, offline-download and subtitle stabilization."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"
def read(path): return (SRC / path).read_text(encoding="utf-8")

gradle = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
home = read("ui/MobileHomeActivity.kt")
settings = read("ui/MobileSettingsActivity.kt")
worker = read("data/OfflineDownloadWorker.kt")
progress_store = read("data/OfflineDownloadProgressStore.kt")
downloads = read("ui/DownloadsActivity.kt")
offline_store = read("data/OfflineContentStore.kt")
network = read("provider/Network.kt")
playback_factory = read("provider/IptvPlaybackFactory.kt")
player = read("ui/MobilePlayerActivity.kt")
parser = read("data/DownloadedSubtitleParser.kt")
overlay = read("ui/DownloadedSubtitleOverlay.kt")
opensubtitles = read("data/OpenSubtitlesClient.kt")
manager = read("data/OfflineDownloadManager.kt")
windows_gates = [
    (ROOT / "scripts/check-phone-regressions.ps1").read_text(encoding="ascii"),
    (ROOT / "scripts/check-gradle-build-config.ps1").read_text(encoding="ascii"),
    (ROOT / "scripts/check-offline-media-downloads.ps1").read_text(encoding="ascii"),
    (ROOT / "scripts/check-opensubtitles-settings.ps1").read_text(encoding="ascii"),
]
windows_gate = "\n".join(windows_gates)

checks = {
    "release identity is 0.10.86 / code 181": 'versionName = "0.10.86"' in gradle and "versionCode = 181" in gradle,
    "Windows regression preflight matches current app version and code": 'versionCode\\s*=\\s*181' in windows_gate and 'versionName\\s*=\\s*\"0\\.10\\.86\"' in windows_gate,
    "home gear opens Settings directly": 'settingsButton.setOnClickListener { startActivity(Intent(this, MobileSettingsActivity::class.java)) }' in home,
    "home itself has no direct source manager shortcut": "showHomeSettings" not in home and "MobileSourceManagerActivity" not in home,
    "source management is reachable inside Settings": 'Manage IPTV sources' in settings and 'MobileSourceManagerActivity::class.java' in settings,
    "first setup still offers Add your first source": 'Add your first source' in home and 'if (allSources.isEmpty())' in home,
    "populated home has no add-source CTA": home.index('if (allSources.isEmpty())') < home.index('renderContinueWatching(sourceIds)'),
    "Continue Watching is a thumbnail rail": 'railTitle = "Continue watching"' in home and 'HorizontalScrollView(this)' in home and 'posterFrame.addView(poster' in home,
    "Continue Watching includes watched progress": 'progressTrack' in home and '"$watched% watched"' in home,
    "Recently Played uses the same horizontal poster rail": 'addContentRail("Recently played"' in home and 'val rail = android.widget.HorizontalScrollView(this)' in home,
    "search swaps only children following the persistent input": home.count('val resultsStart = (body.indexOfChild(homeSearch) + 1)') >= 3,
    "Movies/series/new content, offline and favourites use poster rails": all(x in home for x in ('addContentRail("Recently added movies"', 'addContentRail("Recently added series"', 'addContentRail("Offline content"', 'addContentRail("Favourites"')),
    "download total survives missing transfer Content-Length": 'clearTotal: Boolean = false' in progress_store and 'if (clearTotal) 0L else suppliedTotal.takeIf { it > 0L }' in progress_store,
    "Media3 callback falls back to preflight content length": 'contentLength.takeIf { it > 0L } ?: plan.probe.contentLength' in worker,
    "range-file progress falls back to durable/probed total": 'total.takeIf { it > 0L } ?: previousTotal' in worker,
    "download cards show percentage and bytes of total": 'of ${formatBytes(values.total)} downloaded' in downloads and '${values.percent}%' in downloads,
    "download progress refreshes in-place and survives delayed WorkInfo delivery": 'postDelayed(this, 850L)' in downloads and 'refreshProgressViews()' in downloads,
    "progress display reads actual partial bytes when file engine is active": '"range_file" -> if (partial > 0L)' in downloads and '"$base.download.part"' in downloads,
    "Media3 cache progress is stored without adding stale file bytes": '"media3_cache" -> saved?.downloadedBytes ?: workBytes' in downloads and 'engine = "media3_cache"' in worker,
    "Media3 cache retry resumes the same persisted engine": 'previousProgress?.engine == "media3_cache"' in worker and 'RESUME_MEDIA3_CACHE' in worker,
    "storage budget is checked after stream probe with a known additional-byte estimate": 'expectedAdditionalBytes=$expectedProgressiveBytes' in worker and 'OfflineStorageBudget.checkBeforeStart(applicationContext, expectedProgressiveBytes)' in worker,
    "cache fallback reserves its additional bytes": 'probe.contentLength - cacheBytesBeforeFallback' in worker,
    "successful download record is verified before queue success": 'OfflineContentStore.find(applicationContext, sourceId, kind, itemUid) != null' in worker and 'recordVerified=true' in worker,
    "offline storage rejects partial files smaller than recorded bytes": 'actualBytes >= expectedBytes' in offline_store and 'OFFLINE_FILE_SIZE_MISMATCH' in offline_store,
    "offline cache rejects incomplete cache namespaces": 'OFFLINE_CACHE_SIZE_MISMATCH' in offline_store and 'cachedBytesStrict(context, row.cacheId)' in offline_store,
    "missing offline records remain visible in Needs Attention": 'unavailableRecords(this)' in downloads and 'NEEDS ATTENTION' in downloads,
    "Ready-to-watch rows launch local-only playback": 'putExtra("offlineOnly", true)' in downloads and 'This offline download is incomplete' in player,
    "offline-only playback never silently falls back online": 'if (offlineOnlyRequested && offlineRecord == null)' in player and 'OfflineContentStore.file(this@MobilePlayerActivity, offlineRecord)' in player,
    "file extension prefers response MIME over a CDN token suffix": 'val ext = if (extFromMime != "media") extFromMime' in network,
    "file playback receives saved MIME type": 'activeMimeType = offlineRecord?.mimeType' in player and 'mimeTypeHint = activeMimeType' in player,
    "progressive Media3 download and offline playback share the custom cache key": '.setCustomCacheKey(cacheId)' in read("data/SegmentedMediaDownloader.kt") and 'offlineRecord.cacheKeyMode == "custom"' in player and 'setCustomCacheKey(customCacheKey)' in playback_factory,
    "offline cache playback fails closed on cache miss": 'PlaceholderDataSource.FACTORY' in playback_factory and 'Offline CACHE records use a cache-only source' in playback_factory,
    "subtitle download saves to disk and automatically enables current title": 'SubtitleMemory.save(this@MobilePlayerActivity' in player and 'enableDownloadedSubtitle(downloaded.first)' in player and 'player === playerAtDownloadStart' in player,
    "saved subtitle is auto-enabled when the same title is reopened": 'savedSubtitle?.let { enableDownloadedSubtitle(it.file) }' in player,
    "downloaded subtitles use overlay instead of MediaItem attachment": 'DownloadedSubtitleOverlay' in player and 'mediaItemForPlayback' in player and 'active.setMediaItem(mediaItemForPlayback' in player,
    "subtitle enable method does not prepare or replace video": 'private fun enableDownloadedSubtitle' in player and 'active.setMediaItem' not in player[player.index('private fun enableDownloadedSubtitle'):player.index('private fun searchOpenSubtitles')],
    "subtitle track selection/off hides overlay without stopping video": 'downloadedSubtitleOverlay?.hide()' in player and 'setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)' in player,
    "downloaded subtitle row has red delete action": 'trailingAction = { removeDownloadedSubtitle() }' in player and 'setTextColor(MobileUi.DANGER)' in read("ui/PlayerActionSheet.kt") and 'Delete downloaded subtitle' in player,
    "SRT and WebVTT parser is included": 'parseTimingLine' in parser and 'WEBVTT' in parser and 'fun detectFormat' in parser,
    "ASS/SSA parser is included for downloaded subtitle variants": 'private fun parseAss' in parser and '"ass" to 110' in read("data/SubtitleFileImporter.kt") and '"ssa" to 105' in read("data/SubtitleFileImporter.kt"),
    "subtitle parser supports UTF-8 and UTF-16 BOM/heuristic encodings": 'StandardCharsets.UTF_16LE' in parser and 'StandardCharsets.UTF_16BE' in parser and 'StandardCharsets.UTF_8' in parser,
    "subtitle overlay renders current playback time without changing MediaItem": 'playerProvider()' in overlay and 'currentPlayer.currentPosition' in overlay and 'active.setMediaItem' not in overlay and 'prepare()' not in overlay,
    "subtitle panel's downloaded row exposes a delete affordance and an explicit Off option": 'PlayerPanelChoice("Subtitles off"' in player and 'trailingAction = { removeDownloadedSubtitle() }' in player,
    "OpenSubtitles user-agent matches the known working old app": 'USER_AGENT = "PresyzIPTVPlayer v1.1"' in opensubtitles,
    "download queue metadata is committed before WorkManager enqueue": 'putString(tag, json.toString()).commit()' in manager and 'check(committed)' in manager,
}

failed = [label for label, ok in checks.items() if not ok]
for label, ok in checks.items():
    print(("PASS" if ok else "FAIL") + ": " + label)
if failed:
    raise SystemExit(f"{len(failed)} OTT stabilization checks failed: {failed}")
print(f"PASS: {len(checks)} OTT, offline-download, playability, subtitle and Home contracts")

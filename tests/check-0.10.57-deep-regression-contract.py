#!/usr/bin/env python3
"""Deep source contracts for 0.10.68 subtitle, download, lifecycle and M3U fixes.

These checks inspect implementation wiring. They do not replace Android compilation,
HTTP-provider integration tests, process-death tests, or Samsung-device verification.
"""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"

def read(path: str) -> str:
    return (SRC / path).read_text(encoding="utf-8")

gradle = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
worker = read("data/OfflineDownloadWorker.kt")
progress = read("data/OfflineDownloadProgressStore.kt")
rate = read("data/DownloadRateEstimator.kt")
downloads = read("ui/DownloadsActivity.kt")
network = read("provider/Network.kt")
cache = read("data/OfflineMediaCache.kt")
manager = read("data/OfflineDownloadManager.kt")
mobile_player = read("ui/MobilePlayerActivity.kt")
tv_player = read("ui/PlayerActivity.kt")
overlay = read("ui/DownloadedSubtitleOverlay.kt")
subtitle_parser = read("data/DownloadedSubtitleParser.kt")
subtitle_client = read("data/OpenSubtitlesClient.kt")
subtitle_importer = read("data/SubtitleFileImporter.kt")
m3u = read("provider/M3uProvider.kt")
m3u_variants = read("provider/XtreamM3uExportVariants.kt")
health = read("data/SourceHealth.kt")
catalog = read("data/CatalogRepository.kt")
source_ui = read("ui/MobileSourceActivity.kt")

checks = {
    "release identity is 0.10.86 / versionCode 181": 'versionName = "0.10.86"' in gradle and 'versionCode = 181' in gradle,
    # Download lifecycle: foreground before the single-worker mutex; only explicit UI actions cancel.
    "worker promotes to foreground before queue-lock wait": worker.index('setForeground(foregroundInfo(title))') < worker.index('DOWNLOAD_MUTEX.lock()'),
    "worker does not redundantly wait for foreground promotion inside runDownload": 'setForeground(foregroundInfo(title))' not in worker[worker.index('private suspend fun runDownload'):],
    "worker lock is released only after acquisition, including cancellation": 'var downloadLockAcquired = false' in worker and 'downloadLockAcquired = true' in worker and 'if (downloadLockAcquired) DOWNLOAD_MUTEX.unlock()' in worker,
    "CoroutineWorker final onStopped is not overridden; cancellation persists progress": 'override fun onStopped()' not in worker and 'catch (cancel: CancellationException)' in worker and 'persistStoppedProgress()' in worker and 'stage = "worker_stopped"' in worker,
    "resume baselines are declared before first conditional use": worker.index('var cachedBefore =') < worker.index('if (retainedBytes <= 0L && cachedBefore <= 0L') and worker.index('var retainedBytes =') < worker.index('if (retainedBytes <= 0L && cachedBefore <= 0L'),
    "the transfer failure path refreshes partial bytes before fallback": 'retainedBytes = partialFile.takeIf { it.isFile }?.length()' in worker,
    "unexpected-end-of-stream errors do not trigger immediate Media3 fallback": 'if (isTruncatedTransfer(error)) return false' in worker and 'java.net.ProtocolException' in worker,
    "HTTP 509 is parsed and retried only through WorkManager": r'Response code:\\s*)(\\d{3})' in worker and '504, 509' in worker and 'BackoffPolicy.EXPONENTIAL' in (SRC / 'data/OfflineDownloadManager.kt').read_text(),
    "worker records foreground readiness and stop diagnostics": 'FOREGROUND_READY' in worker and 'WORKER_STOPPED' in worker,
    "Downloads onStop only removes UI ticker": 'override fun onStop()' in downloads and 'progressHandler.removeCallbacks(progressTicker)' in downloads and 'OfflineDownloadManager.cancel' not in downloads[downloads.index('override fun onStop()'):downloads.index('private data class QueueRow')],
    "Downloads onStart restarts ticker": 'override fun onStart()' in downloads and 'progressHandler.post(progressTicker)' in downloads,
    "persistent progress keeps known total if transfer omits Content-Length": 'if (clearTotal) 0L else suppliedTotal.takeIf { it > 0L }' in progress,
    "resume and worker stop reset stale speed and ETA": 'speedBytesPerSecond = 0L, etaSeconds = -1L' in worker,
    "rate estimator has smoothing and stale-sample expiry": 'private val smoothing: Double = 0.30' in rate and 'staleAfterMs: Long = 5_000L' in rate and 'lastProgressAtMs' in rate,
    "Downloads UI renders live speed and ETA": 'formatSpeed(values.speedBytesPerSecond)' in downloads and 'formatDuration(values.etaSeconds)' in downloads,
    "Downloads UI preserves zero/-1 durable speed and ETA instead of stale WorkInfo": 'val speed = saved?.speedBytesPerSecond ?: workSpeed.coerceAtLeast(0L)' in downloads and 'val eta = saved?.etaSeconds ?: workEta' in downloads,
    "unknown-total segmented streams say ETA is unavailable": 'time remaining unavailable for this stream format' in downloads,
    # Resume uses a validator when available, otherwise a 64 KiB overlap verified against the saved tail.
    "HTTP Range resume plans saved bytes with or without a validator": 'ProgressiveResumePolicy.createPlan(' in network and 'hasStableValidator = resumeValidator != null' in network and 'DEFAULT_OVERLAP_BYTES = 64 * 1024L' in read("provider/ProgressiveResumePolicy.kt"),
    "resume sends If-Range only when a stable validator exists": 'if (resumeValidator != null) requestHeaders["If-Range"] = resumeValidator' in network,
    "resume verifies response window and exact overlap before append": 'isUsableRangeWindow(' in network and 'overlapMatches(savedOverlap, remoteOverlap)' in network and 'RandomAccessFile(file, "r")' in network,
    "resume checks exact returned ETag and Last-Modified when using validators": 'responseEtag != strongEtag' in network and 'responseLastModified != expectedLastModified' in network,
    "HTTP 200 resume fallback compares prefix instead of truncating original": 'val reconcileFullResponse = previousBytes > 0L && response.code == 200' in network and 'prefixMatches' in network and 'oldPrefixInput' in network,
    "HTTP 200 full-response fallback is reported provisionally before body transfer": 'if (response.code == 200)' in network and 'onResumeStatus(previousBytes, response.code, null, null, 0L)' in network and 'RANGE_200_FULL_RESPONSE_PREFIX_VERIFY_PENDING' in worker,
    "HTTP 200 is classified as unsupported Range only after matching the saved prefix": 'val serverIgnoredRange = responseCode == 200 && rangeStart == priorBytes && rangeWasRequested' in worker and 'prefixMatches=true' in worker and 'RANGE_UNSUPPORTED_RESTART_FROM_ZERO' in worker,
    "HTTP 200 with a different prefix is distinguished as a changed source": 'val sourceChangedDuringResume = responseCode == 200 && rangeStart != null && rangeStart != priorBytes' in worker and 'RANGE_200_SOURCE_CHANGED_SAFE_RESTART' in worker and 'source appears to have changed' in worker,
    "206 resume success is logged only after validator or overlap verification": network.index('overlapMatches(savedOverlap, remoteOverlap)') < network.index('onResumeStatus(previousBytes, response.code, rangeStart, rangeTotal, verifiedOverlapBytes)'),
    "Downloads UI explains why a provider forced a byte-zero transfer": 'resumeNotice = saved?.resumeNotice.orEmpty()' in downloads and 'values.resumeNotice' in downloads and 'setResumeNotice' in progress,
    "failed/cancelled transfer syncs staging bytes": 'fileOutput.fd.sync()' in network,
    "Media3 partial seeding verifies copied byte count": 'seedProgressivePartial' in cache and 'destination.length() == length' in cache and 'output.fd.sync()' in cache,
    "media3 cache/file engine transition avoids combining unvalidated spans": 'resume_without_validator_full_verify' in worker and 'OfflineMediaCache.remove(applicationContext, cacheId)' in worker,
    "progress rate baseline is reset after engine selection": 'activeEngineBaseline' in worker and 'downloadRateEstimator.reset(activeEngineBaseline' in worker,
    "only transient network classes are retried": all(s in worker for s in ('408, 416, 425, 429, 500, 502, 503, 504, 509')),
    # Subtitle: overlay only, bounded parsing, diagnostics, safe archive extraction.
    "downloaded subtitle overlay never alters MediaItem or prepares video": 'currentPlayer.currentPosition' in overlay and 'setMediaItem(' not in overlay and 'prepare()' not in overlay,
    "mobile title reopen restores subtitle through the same overlay helper": 'savedSubtitle?.let { enableDownloadedSubtitle(it.file) }' in mobile_player,
    "mobile download success enables the saved file through same helper": 'enableDownloadedSubtitle(downloaded.first)' in mobile_player,
    "subtitle enable helper does not reprepare or replace MediaItem": 'private fun enableDownloadedSubtitle' in mobile_player and 'active.setMediaItem' not in mobile_player[mobile_player.index('private fun enableDownloadedSubtitle'):mobile_player.index('private fun searchOpenSubtitles')],
    "subtitle parse runs through bounded parser": 'DownloadedSubtitleParser' in mobile_player and 'file.length() in 1..(8L * 1024L * 1024L)' in subtitle_parser and 'cues.size < 8_000' in subtitle_parser,
    "subtitle overlay guards player access and releases timer": 'runCatching {' in overlay and 'handler.removeCallbacks(ticker)' in overlay and 'fun release()' in overlay,
    "TV external subtitle path uses isolated overlay": 'DownloadedSubtitleOverlay' in tv_player and 'fun attachSubtitle' in tv_player,
    "player codec failures are recorded with subtitle state": '"PLAYER_ERROR"' in mobile_player and 'downloadedSubtitleOverlayActive=' in mobile_player and 'PlaybackDiagnostics.codecDetails(error)' in mobile_player,
    "subtitle ZIP extraction bounds entries and total expanded size": 'entries++' in subtitle_importer and 'entries <= MAX_ARCHIVE_ENTRIES' in subtitle_importer and 'expanded <= MAX_ARCHIVE_EXPANSION' in subtitle_importer and '16 * 1024 * 1024' in subtitle_importer and '24 * 1024 * 1024' in subtitle_importer,
    "OpenSubtitles optional account login is restored with the legacy client User-Agent": 'PresyzIPTVPlayer v1.1' in subtitle_client and 'Authorization", "Bearer ${it.token}"' in subtitle_client,
    "OpenSubtitles HTML/non-JSON response now reports HTTP status and content type": 'returned an unreadable response (HTTP ${response.code}, $endpoint, $contentType)' in subtitle_client,
    # Screen wake behaviour should be scoped to active foreground playback and pause correctly.
    "phone keep-screen-on requires resumed Activity, playWhenReady and active playback state": 'playerActivityResumed && !isFinishing && player === active && active.playWhenReady' in mobile_player and 'Player.STATE_BUFFERING || active.playbackState == Player.STATE_READY' in mobile_player,
    "phone updates screen flag on resume, playWhenReady and playback state": all(x in mobile_player for x in ('override fun onResume()', 'override fun onPlayWhenReadyChanged', 'override fun onPlaybackStateChanged')),
    "phone clears keep-screen-on on stop": 'window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)' in mobile_player,
    "TV overlay ticker pauses on stop and resumes on foreground": 'externalSubtitleOverlay?.pause()' in tv_player and 'externalSubtitleOverlay?.resume()' in tv_player,
    # M3U parser/retry/health probe.
    "M3U parser empty response is considered retryable": 'message.contains("no usable M3U stream entries"' in m3u and 'message.contains("no usable entries were found in its first 500 lines"' in m3u,
    "Xtream get.php fallback tries m3u_plus/m3u and ts/m3u8": '"m3u_plus", "m3u"' in m3u_variants and '"ts", "m3u8"' in m3u_variants and 'XtreamM3uExportVariants.candidates(url)' in m3u,
    "M3U health probe shares importer fallback": 'M3uProvider.probe(source)' in health and 'getPhpExportVariants(request.url)' in m3u,
    "M3U health probe rejects empty first-500-lines response": 'throw IOException(' in m3u and 'no usable entries were found in its first 500 lines' in m3u,
    "catalog scan stages rows and commits only after successful scan": 'db.commitScan(session,source.id,kinds)' in catalog and 'db.abortScan(session)' in catalog and 'putScanMedia(session' in catalog,
    "source UI exposes VOD-only classification mode": 'VOD only' in source_ui or 'VOD-only' in source_ui or '"vod"' in source_ui,
}

failed = [name for name, ok in checks.items() if not ok]
for name, ok in checks.items():
    print(("PASS" if ok else "FAIL") + ": " + name)
if failed:
    raise SystemExit(f"{len(failed)} deep regression contracts failed: {failed}")
print(f"PASS: {len(checks)} deep source contracts")
print("NOT VERIFIED: Android Gradle build/lint/APK, real CDN range semantics, process death/restart, provider-specific M3U exports, subtitle decoding on Samsung S25, or Android OEM background restrictions.")

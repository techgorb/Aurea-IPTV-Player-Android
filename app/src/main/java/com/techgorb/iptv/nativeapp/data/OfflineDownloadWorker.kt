package com.techgorb.iptv.nativeapp.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.techgorb.iptv.nativeapp.R
import com.techgorb.iptv.nativeapp.provider.Network
import com.techgorb.iptv.nativeapp.provider.PlaylistUrls
import com.techgorb.iptv.nativeapp.provider.XtreamProvider
import com.techgorb.iptv.nativeapp.provider.XtreamM3uApiCapability
import com.techgorb.iptv.nativeapp.provider.SourceMediaResolver
import com.techgorb.iptv.nativeapp.provider.XtreamMediaLocation
import com.techgorb.iptv.nativeapp.provider.IptvRequestProfiles
import com.techgorb.iptv.nativeapp.ui.DownloadsActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicInteger

class OfflineDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    /** Serialize offline transfers so parallel jobs cannot race the shared storage budget. */
    override suspend fun doWork(): Result {
        var downloadLockAcquired = false
        try {
            // Promote every queued worker to foreground before it waits for the single
            // download slot. Otherwise a second job could sit behind DOWNLOAD_MUTEX while
            // backgrounded without a foreground-service notification and be stopped by
            // Android before it ever begins transferring bytes.
            val title = inputData.getString(KEY_TITLE).orEmpty().ifBlank { "Offline media" }
            try {
                setForeground(foregroundInfo(title))
                DownloadDebugLog.record(applicationContext, "FOREGROUND_READY", "notification_service=ready slot=waiting_or_active")
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                DownloadDebugLog.recordFailure(applicationContext, "foreground_notification", error)
                val message = DownloadDebugLog.userFacingError(error)
                return if (shouldRetry(error) && runAttemptCount < MAX_NETWORK_RETRIES)
                    Result.retry() else Result.failure(workDataOf(KEY_ERROR to message, KEY_DIAGNOSTIC to "See Settings > App log"))
            }

            DOWNLOAD_MUTEX.lock()
            downloadLockAcquired = true
            return runDownload()
        } catch (cancel: CancellationException) {
            // CoroutineWorker owns a final onStopped() implementation. WorkManager
            // cancellation reaches this coroutine as CancellationException, so persist
            // the last durable byte count here instead of overriding onStopped().
            runCatching { persistStoppedProgress() }
            runCatching { removeIfCancelled() }
            throw cancel
        } finally {
            if (downloadLockAcquired) DOWNLOAD_MUTEX.unlock()
        }
    }

    /** Cancelled (not paused): what the transfer wrote after the cancel goes too. */
    private fun removeIfCancelled() {
        val sourceId = inputData.getLong(KEY_SOURCE, -1L)
        val uid = inputData.getString(KEY_UID).orEmpty()
        val kind = runCatching { Kind.valueOf(inputData.getString(KEY_KIND).orEmpty()) }.getOrNull() ?: return
        if (!OfflineDownloadManager.isCancelled(applicationContext, sourceId, kind, uid)) return
        OfflineContentStore.deletePartial(applicationContext, sourceId, kind, uid)
        // What the transfer wrote between the cancel and stopping: without this the bytes
        // stayed on the device (1.26 GB with an empty Downloads screen).
        runCatching { OfflineMediaCache.remove(applicationContext, OfflineContentStore.stableCacheId(sourceId, kind, uid)) }
        OfflineDownloadProgressStore.clear(applicationContext, sourceId, kind, uid)
    }

    /** Save a resumable queue snapshot when WorkManager pauses/stops this coroutine. */
    private fun persistStoppedProgress() {
        val sourceId = inputData.getLong(KEY_SOURCE, -1L)
        val uid = inputData.getString(KEY_UID).orEmpty()
        val kind = runCatching { Kind.valueOf(inputData.getString(KEY_KIND).orEmpty()) }.getOrNull()
        DownloadDebugLog.record(applicationContext, "WORKER_STOPPED",
            "workId=$id sourceIdValid=${sourceId > 0L} uidPresent=${uid.isNotBlank()} kind=${kind?.name ?: "unknown"} " +
                "userPaused=${kind?.let { OfflineDownloadManager.isPaused(applicationContext, sourceId, it, uid) } == true} " +
                "partialAndCacheStatePreserved=true sdk=${Build.VERSION.SDK_INT}")
        if (kind != null && sourceId > 0L && uid.isNotBlank() && kind != Kind.LIVE) {
            runCatching {
                val previous = OfflineDownloadProgressStore.read(applicationContext, sourceId, kind, uid) ?: return@runCatching
                OfflineDownloadProgressStore.update(applicationContext, sourceId, kind, uid,
                    previous.downloadedBytes, previous.totalBytes, previous.format,
                    engine = previous.engine, stage = "worker_stopped", synchronous = true,
                    speedBytesPerSecond = 0L, etaSeconds = -1L)
            }.onFailure { error ->
                DownloadDebugLog.recordFailure(applicationContext, "persist_stopped_progress", error)
            }
        }
    }

    private val lastProgressPublishAtMs = AtomicLong(0L)
    private val lastProgressPublishBytes = AtomicLong(0L)
    private val lastStorageCheckAtMs = AtomicLong(0L)
    private val lastProgressLogAtMs = AtomicLong(0L)
    private val downloadRateEstimator = DownloadRateEstimator()

    @OptIn(UnstableApi::class)
    private suspend fun runDownload(): Result {
        val sourceId = inputData.getLong(KEY_SOURCE, -1L)
        val itemUid = inputData.getString(KEY_UID).orEmpty()
        val rawKind = inputData.getString(KEY_KIND).orEmpty()
        DownloadDebugLog.record(applicationContext, "WORKER_STARTED",
            "workId=$id attempt=${runAttemptCount + 1} sourceId=$sourceId kind=$rawKind uidPresent=${itemUid.isNotBlank()}")
        val kind = runCatching { Kind.valueOf(rawKind) }.getOrNull() ?: run {
            DownloadDebugLog.record(applicationContext, "INVALID_JOB", "reason=missing_or_invalid_media_kind")
            return Result.failure(workDataOf(KEY_ERROR to "The download job has invalid media information."))
        }
        if (sourceId <= 0L || itemUid.isBlank() || kind == Kind.LIVE) {
            DownloadDebugLog.record(applicationContext, "INVALID_JOB", "sourceIdValid=${sourceId > 0L} uidPresent=${itemUid.isNotBlank()} kind=${kind.name}")
            return Result.failure(workDataOf(KEY_ERROR to "The download job has invalid media information."))
        }

        val title = inputData.getString(KEY_TITLE).orEmpty().ifBlank { "Offline media" }
        var stage = "database_lookup"
        return try {
            val db = CatalogDatabase(applicationContext)
            val source = db.source(sourceId) ?: error("The source is no longer available")
            val xtreamSource = XtreamM3uApiCapability.providerSource(applicationContext, source)
            val usesXtreamApi = xtreamSource != null
            DownloadDebugLog.record(applicationContext, "SOURCE_FOUND", "sourceId=$sourceId sourceType=${source.type.name} providerProtocol=${if (usesXtreamApi) "XTREAM_API" else source.type.name} redirects=${source.followRedirects} insecureHttpApproved=${source.allowInsecureHttp}")
            var item = db.mediaById(sourceId, kind, itemUid) ?: error("The catalogue entry is no longer available")
            // A verified get.php companion is useful for API-only catalogue rows,
            // but a real M3U entry URL remains authoritative. Do not apply Xtream
            // VOD retries or the Xtream download identity to an ordinary M3U URL.
            val usesXtreamMediaRoute = source.type == SourceType.XTREAM ||
                (source.type == SourceType.M3U && usesXtreamApi && item.url.isBlank())
            DownloadDebugLog.record(applicationContext, "MEDIA_FOUND", "kind=${kind.name} mediaIdPresent=${item.id.isNotBlank()} artworkPresent=${item.artwork.isNotBlank()} xtreamMediaRoute=$usesXtreamMediaRoute")

            stage = "resolve_stream_url"
            var resolvedUrl = CatalogRepository(db).resolve(source, item)
            if (resolvedUrl.isBlank()) error("The provider did not return a media URL")
            if (usesXtreamMediaRoute) {
                val route = when (kind) {
                    Kind.LIVE -> "live"
                    Kind.MOVIE -> "movie"
                    Kind.SERIES -> "series"
                }
                val streamId = (if (kind == Kind.SERIES && item.parentId.isNotBlank())
                    item.id.substringAfterLast('/') else item.id)
                    .filter { it.isLetterOrDigit() || it in "-._~" }.take(64)
                val extension = item.extension.ifBlank { if (kind == Kind.LIVE) "ts" else "mp4" }
                    .filter(Char::isLetterOrDigit).take(12).ifBlank { "unknown" }
                DownloadDebugLog.record(applicationContext, "XTREAM_DOWNLOAD_TARGET",
                    "route=$route streamId=$streamId extension=$extension")
            }
            var parsed = PlaylistUrls.parse(resolvedUrl)
            val sourceDefaults = PlaylistUrls.parse(source.server).headers
            var requestHeaders = (sourceDefaults + parsed.headers).toMutableMap()
            // Use AUREA's own client identity by default. Explicit provider/playlist
            // headers and per-source download preferences always take precedence.
            val networkPrefs = applicationContext.getSharedPreferences(
                "native_tv_playback_network", Context.MODE_PRIVATE
            )
            val downloadAgentPreference = networkPrefs
                .getString("download_user_agent_${source.id}", "").orEmpty().trim()
            val sourceOrPlaylistAgent = requestHeaders.entries
                .firstOrNull { it.key.equals("User-Agent", true) }?.value
            val playerAgent = networkPrefs.getString("user_agent_${source.id}", "").orEmpty().trim()
            val downloadProfile = DownloadUserAgentPolicy.select(
                preference = downloadAgentPreference,
                sourceOrPlaylistUserAgent = sourceOrPlaylistAgent,
                playerUserAgent = playerAgent,
                defaultUserAgent = IptvRequestProfiles.aureaUserAgent(Build.VERSION.RELEASE)
            )
            val downloadAgentMode = downloadProfile.mode
            // A source/playlist User-Agent remains authoritative under the default
            // setting; Match Player and Custom explicitly override it.
            DownloadUserAgentPolicy.apply(requestHeaders, downloadProfile)
            // Avoid transparent gzip/decompression so file length, byte-range resume
            // and storage accounting refer to the exact media bytes on the server.
            requestHeaders.keys.filter { it.equals("Accept-Encoding", true) }.toList()
                .forEach(requestHeaders::remove)
            requestHeaders["Accept-Encoding"] = "identity"
            DownloadDebugLog.record(applicationContext, "DOWNLOAD_REQUEST_PROFILE",
                "userAgentMode=$downloadAgentMode acceptEncoding=identity providerIcyMetadata=${requestHeaders.keys.any { it.equals("Icy-MetaData", true) }} redirectHandling=provider_then_cdn rangeResume=true")
            DownloadDebugLog.record(applicationContext, "STREAM_RESOLVED",
                "urlPresent=true scheme=${runCatching { android.net.Uri.parse(parsed.url).scheme }.getOrNull() ?: "unknown"} hostPresent=${!runCatching { android.net.Uri.parse(parsed.url).host }.getOrNull().isNullOrBlank()} headersCount=${requestHeaders.size} userAgentPresent=${requestHeaders.keys.any { it.equals("User-Agent", true) }}")

            stage = "private_storage_check"
            DownloadDebugLog.record(applicationContext, "STORAGE_VALIDATION_STARTED", "scope=app_private path=downloads")
            val directory = OfflineContentStore.downloadsDirectory(applicationContext)
            if (!directory.exists() && !directory.mkdirs()) error("Could not create the app-private download directory")
            if (!directory.isDirectory || !directory.canWrite()) error("App-private download directory is not writable")
            DownloadDebugLog.record(applicationContext, "STORAGE_VALIDATION_PASSED", "location=app_private filesDir downloads writable=true usableBytes=${directory.usableSpace}")
            DownloadDebugLog.record(applicationContext, "STORAGE_READY", "location=app_private filesDir downloads writable=true usableBytes=${directory.usableSpace}")

            val base = OfflineContentStore.stableFileBase(source.id, kind, item.uid)
            val partialFile = File(directory, "$base.download.part")
            val cacheId = OfflineContentStore.stableCacheId(source.id, kind, item.uid)
            val previousProgress = OfflineDownloadProgressStore.read(applicationContext, sourceId, kind, itemUid)
            // Resolve the actual durable baselines before inspecting or clearing stale
            // resume notices. These declarations must precede every use in this block.
            // Once a provider's range/file path has failed and the worker has selected
            // Media3, WorkManager retries continue the same cache rather than repeatedly
            // restarting the known-failing file path.
            var resumeViaMedia3 = previousProgress?.engine == "media3_cache"
            var cachedBefore = if (resumeViaMedia3) OfflineMediaCache.cachedBytes(applicationContext, cacheId) else 0L
            // Keep any old range-file partial until a replacement cache is verified.
            // A Media3 progressive cache can be resumed safely only when the source
            // returned a stable entity validator. If it did not, prefer the direct
            // downloader's full-response/prefix-comparison recovery instead of silently
            // joining cached spans from two different versions of a title.
            var retainedBytes = partialFile.takeIf { it.isFile }?.length()?.coerceAtLeast(0L) ?: 0L
            if (retainedBytes <= 0L && cachedBefore <= 0L && !previousProgress?.resumeNotice.isNullOrBlank()) {
                // Do not carry an old resume warning into a genuinely new full download.
                OfflineDownloadProgressStore.setResumeNotice(applicationContext, sourceId, kind, itemUid, "")
            }
            val hasStableResumeValidator = previousProgress?.etag?.let { it.isNotBlank() && !it.startsWith("W/", true) } == true ||
                previousProgress?.lastModified?.isNotBlank() == true
            if (resumeViaMedia3 && previousProgress?.format.equals("progressive", true) && cachedBefore > 0L && !hasStableResumeValidator) {
                OfflineMediaCache.remove(applicationContext, cacheId)
                cachedBefore = 0L
                if (retainedBytes > 0L) {
                    resumeViaMedia3 = false
                    OfflineDownloadProgressStore.update(applicationContext, sourceId, kind, itemUid,
                        retainedBytes, previousProgress?.totalBytes ?: 0L, "progressive",
                        engine = "range_file", stage = "resume_without_validator_full_verify", synchronous = true,
                        speedBytesPerSecond = 0L, etaSeconds = -1L)
                    DownloadDebugLog.record(applicationContext, "MEDIA3_CACHE_TO_RANGE_FILE",
                        "reason=missing_stable_validator retainedPartialPreserved=true cacheCleared=true nextAttempt=full_response_prefix_verify")
                } else {
                    OfflineDownloadProgressStore.update(applicationContext, sourceId, kind, itemUid,
                        0L, previousProgress?.totalBytes ?: 0L, "progressive",
                        engine = "range_file", stage = "resume_without_validator_restart", synchronous = true,
                        speedBytesPerSecond = 0L, etaSeconds = -1L)
                    resumeViaMedia3 = false
                    DownloadDebugLog.record(applicationContext, "MEDIA3_CACHE_RESET_NO_VALIDATOR",
                        "reason=missing_stable_validator cacheCleared=true partialPresent=false nextAttempt=clean_file_transfer")
                }
            }
            downloadRateEstimator.reset(if (resumeViaMedia3) cachedBefore else retainedBytes, SystemClock.elapsedRealtime())
            if (resumeViaMedia3) {
                OfflineDownloadProgressStore.update(applicationContext, sourceId, kind, itemUid,
                    cachedBefore, previousProgress?.totalBytes ?: 0L, previousProgress?.format ?: "progressive",
                    engine = "media3_cache", stage = "progressive_media3_resume", synchronous = true,
                    speedBytesPerSecond = 0L, etaSeconds = -1L)
                setProgress(workDataOf(KEY_PROGRESS_BYTES to cachedBefore,
                    KEY_TOTAL_BYTES to (previousProgress?.totalBytes ?: 0L),
                    KEY_PROGRESS_PERCENT to (previousProgress?.percent ?: -1),
                    KEY_PROGRESS_FORMAT to (previousProgress?.format ?: "progressive"),
                    KEY_SPEED_BYTES_PER_SECOND to 0L, KEY_ETA_SECONDS to -1L))
                runCatching { notifyProgress(title, cachedBefore, previousProgress?.totalBytes ?: 0L,
                    previousProgress?.percent ?: -1, 0L, -1L) }
                DownloadDebugLog.record(applicationContext, "RESUME_MEDIA3_CACHE", "cachedBytes=$cachedBefore")
            } else if (retainedBytes > 0L) {
                OfflineDownloadProgressStore.update(applicationContext, sourceId, kind, itemUid,
                    retainedBytes, previousProgress?.totalBytes ?: 0L, "progressive",
                    engine = "range_file", stage = "progressive_file_resume", synchronous = true,
                    speedBytesPerSecond = 0L, etaSeconds = -1L)
                setProgress(workDataOf(KEY_PROGRESS_BYTES to retainedBytes,
                    KEY_TOTAL_BYTES to (previousProgress?.totalBytes ?: 0L),
                    KEY_PROGRESS_PERCENT to (previousProgress?.percent ?: -1), KEY_PROGRESS_FORMAT to "progressive",
                    KEY_SPEED_BYTES_PER_SECOND to 0L, KEY_ETA_SECONDS to -1L))
                runCatching { notifyProgress(title, retainedBytes, previousProgress?.totalBytes ?: 0L, previousProgress?.percent ?: -1) }
                DownloadDebugLog.record(applicationContext, "RESUME_PARTIAL", "retainedBytes=$retainedBytes")
            }

            stage = "inspect_stream_format"
            val inspection = try {
                Network.inspectDownloadStream(
                    parsed.url, requestHeaders, source.followRedirects, source.allowInsecureHttp
                )
            } catch (originalError: IOException) {
                val status = Regex("(?i)HTTP\\s+(401|403|404)").find(originalError.message.orEmpty())
                    ?.groupValues?.getOrNull(1)?.toIntOrNull()
                // Provider-issued VOD links can expire independently of the catalogue.
                // Refresh native Xtream/API-only rows through get_vod_info/get_series_info,
                // and Stalker rows through a new MAG portal handshake. A direct M3U URL
                // remains authoritative and is never rewritten as an Xtream route.
                val shouldRefreshProvider = kind != Kind.LIVE && status in setOf(401, 403, 404) &&
                    (usesXtreamMediaRoute || source.type == SourceType.STALKER)
                if (!shouldRefreshProvider) throw originalError

                val originalProbeUrl = parsed.url
                val originalProbeHeaders = parsed.headers
                val previousExtension = item.extension.ifBlank { "unknown" }
                val refreshedLocation: XtreamMediaLocation? = if (usesXtreamMediaRoute) {
                    DownloadDebugLog.record(applicationContext, "XTREAM_DOWNLOAD_LOCATION_LOOKUP_STARTED",
                        "kind=${kind.name} previousExtension=$previousExtension reason=initial_media_http_$status")
                    val xtreamProvider = XtreamProvider(xtreamSource ?: throw IOException("Xtream API source is unavailable"))
                    val location = try {
                        xtreamProvider.refreshMediaLocation(item, forceServerRefresh = true)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (lookupError: Exception) {
                        DownloadDebugLog.record(applicationContext, "XTREAM_DOWNLOAD_EXTENSION_LOOKUP_FAILED",
                            "failureType=${lookupError.javaClass.simpleName} originalHttpStatus=$status")
                        throw originalError
                    }
                    if (location == null) {
                        DownloadDebugLog.record(applicationContext, "XTREAM_DOWNLOAD_LOCATION_NOT_AVAILABLE",
                            "previousExtension=$previousExtension providerLocationPresent=false originalHttpStatus=$status")
                        throw originalError
                    }
                    resolvedUrl = xtreamProvider.playbackUrl(item, location)
                    location
                } else {
                    DownloadDebugLog.record(applicationContext, "STALKER_DOWNLOAD_LINK_REFRESH_STARTED",
                        "kind=${kind.name} reason=initial_media_http_$status")
                    resolvedUrl = try {
                        SourceMediaResolver.resolve(applicationContext, source, item, forceProviderRefresh = true)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (lookupError: Exception) {
                        DownloadDebugLog.record(applicationContext, "STALKER_DOWNLOAD_LINK_REFRESH_FAILED",
                            "failureType=${lookupError.javaClass.simpleName} originalHttpStatus=$status")
                        throw originalError
                    }
                    null
                }
                parsed = PlaylistUrls.parse(resolvedUrl)
                val urlChanged = parsed.url != originalProbeUrl
                val mediaHeadersChanged = parsed.headers != originalProbeHeaders
                // Xtream 404 recovery is valid only when authoritative provider
                // detail data produces a different media URL. A header-only change
                // must not turn a deterministic 404 into a same-URL retry. Stalker
                // MAG sessions may rotate the authorization headers while retaining
                // the create_link URL, so that provider has a distinct rule.
                val retryAllowed = if (usesXtreamMediaRoute) {
                    com.techgorb.iptv.nativeapp.provider.ProviderRefreshRetryPolicy
                        .shouldRetryXtream(originalProbeUrl, parsed.url)
                } else {
                    com.techgorb.iptv.nativeapp.provider.ProviderRefreshRetryPolicy
                        .shouldRetryStalker(originalProbeUrl, parsed.url, originalProbeHeaders, parsed.headers)
                }
                if (!retryAllowed) {
                    DownloadDebugLog.record(applicationContext,
                        if (usesXtreamMediaRoute) "XTREAM_DOWNLOAD_LOCATION_UNCHANGED" else "STALKER_DOWNLOAD_LINK_UNCHANGED",
                        "urlChanged=$urlChanged headersChanged=$mediaHeadersChanged retry=false originalHttpStatus=$status")
                    throw originalError
                }

                // Persist a changed Xtream extension before retrying. The provider stream
                // ID stays a transport locator and never replaces the local item identity.
                if (refreshedLocation != null && !refreshedLocation.extension.equals(item.extension, true)) {
                    val refreshed = item.copy(extension = refreshedLocation.extension)
                    db.putMedia(listOf(refreshed))
                    val persisted = db.mediaById(sourceId, kind, itemUid)
                    if (persisted?.extension?.equals(refreshed.extension, ignoreCase = true) != true) {
                        DownloadDebugLog.record(applicationContext, "XTREAM_DOWNLOAD_EXTENSION_PERSIST_FAILED",
                            "newExtension=${refreshed.extension} retry=false")
                        throw IOException("The corrected provider media extension could not be saved", originalError)
                    }
                    item = refreshed
                }
                requestHeaders = (sourceDefaults + parsed.headers).toMutableMap()
                DownloadUserAgentPolicy.apply(requestHeaders, downloadProfile)
                requestHeaders.keys.filter { it.equals("Accept-Encoding", true) }.toList()
                    .forEach(requestHeaders::remove)
                requestHeaders["Accept-Encoding"] = "identity"
                if (refreshedLocation != null) {
                    DownloadDebugLog.record(applicationContext, "XTREAM_DOWNLOAD_LOCATION_REFRESHED",
                        "previousExtension=$previousExtension newExtension=${refreshedLocation.extension} streamIdChanged=${refreshedLocation.streamId != (if (kind == Kind.SERIES) item.id.substringAfterLast('/') else item.id)} urlChanged=$urlChanged headersChanged=$mediaHeadersChanged route=${if (kind == Kind.MOVIE) "movie" else "series"} originalHttpStatus=$status immediateRetry=true")
                } else {
                    DownloadDebugLog.record(applicationContext, "STALKER_DOWNLOAD_LINK_REFRESHED",
                        "urlChanged=$urlChanged headersChanged=$mediaHeadersChanged originalHttpStatus=$status immediateRetry=true")
                }
                try {
                    Network.inspectDownloadStream(
                        parsed.url, requestHeaders, source.followRedirects, source.allowInsecureHttp
                    )
                } catch (retryError: IOException) {
                    DownloadDebugLog.record(applicationContext,
                        if (refreshedLocation != null) "XTREAM_DOWNLOAD_LOCATION_RETRY_FAILED" else "STALKER_DOWNLOAD_LINK_RETRY_FAILED",
                        "failureType=${retryError.javaClass.simpleName} httpStatus=${Regex("(?i)HTTP\\s+(\\d{3})").find(retryError.message.orEmpty())?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0}")
                    throw retryError
                }
            }
            val probe = OfflineStreamProbe(
                finalUrl = inspection.finalUrl,
                mimeType = inspection.mimeType,
                contentLength = inspection.contentLength,
                effectiveHeaders = inspection.effectiveHeaders,
                preview = inspection.preview
            )
            val plan = SegmentedMediaDownloader.plan(probe)
            val segmentedFormat = plan.format != OfflineStreamFormat.PROGRESSIVE
            if (segmentedFormat) {
                val cachedSegments = OfflineMediaCache.cachedBytes(applicationContext, cacheId)
                OfflineDownloadProgressStore.update(applicationContext, sourceId, kind, itemUid,
                    cachedSegments, 0L, plan.format.label, engine = "media3_cache",
                    stage = "segmented_media3_download", synchronous = true, clearTotal = true,
                    speedBytesPerSecond = 0L, etaSeconds = -1L)
                setProgress(workDataOf(KEY_PROGRESS_BYTES to cachedSegments, KEY_TOTAL_BYTES to 0L,
                    KEY_PROGRESS_PERCENT to -1, KEY_PROGRESS_FORMAT to plan.format.label,
                    KEY_SPEED_BYTES_PER_SECOND to 0L, KEY_ETA_SECONDS to -1L))
                runCatching { notifyProgress(title, cachedSegments, 0L, -1, 0L, -1L) }
                DownloadDebugLog.record(applicationContext, "SEGMENTED_PROGRESS_INDETERMINATE",
                    "format=${plan.format.label} manifestLength=${probe.contentLength} wholeResourceLength=unknown")
            }
            // The staging file is already included in currentOfflineBytes. Reserve only
            // the bytes still expected, including on resume; never bypass the aggregate
            // quota merely because a partial file exists.
            val useMedia3ForProgressive = plan.format == OfflineStreamFormat.PROGRESSIVE && resumeViaMedia3
            val alreadyDownloadedBytes = if (useMedia3ForProgressive) cachedBefore else retainedBytes
            // The estimator must start from the active engine's real byte baseline.
            // Reusing a .part-file baseline after switching to Media3 (or vice versa)
            // produces a false speed spike and a wildly incorrect remaining-time value.
            val activeEngineBaseline = if (plan.format == OfflineStreamFormat.PROGRESSIVE) {
                if (useMedia3ForProgressive) cachedBefore else retainedBytes
            } else OfflineMediaCache.cachedBytes(applicationContext, cacheId)
            downloadRateEstimator.reset(activeEngineBaseline, SystemClock.elapsedRealtime())
            val expectedProgressiveBytes = if (plan.format == OfflineStreamFormat.PROGRESSIVE && probe.contentLength > 0L) {
                // A direct Range request may be ignored by the provider (HTTP 200),
                // forcing a full restart. Reserve the full file for that engine.
                // A Media3 cache resume, by contrast, has durable byte-range state.
                if (useMedia3ForProgressive) (probe.contentLength - alreadyDownloadedBytes).coerceAtLeast(0L)
                else probe.contentLength
            } else 0L
            DownloadDebugLog.record(applicationContext, "STORAGE_BUDGET_VALIDATION_STARTED",
                "expectedAdditionalBytes=$expectedProgressiveBytes alreadyDownloadedBytes=$alreadyDownloadedBytes engine=${if (useMedia3ForProgressive) "media3_cache" else "range_file"} format=${plan.format.label}")
            OfflineStorageBudget.checkBeforeStart(applicationContext, expectedProgressiveBytes)
            DownloadDebugLog.record(applicationContext, "STORAGE_BUDGET_VALIDATION_PASSED",
                "expectedAdditionalBytes=$expectedProgressiveBytes retainedBytes=$retainedBytes format=${plan.format.label}")
            if (plan.format == OfflineStreamFormat.PROGRESSIVE && probe.contentLength > 0L) {
                val initialBytes = (if (useMedia3ForProgressive) cachedBefore else retainedBytes).coerceAtMost(probe.contentLength)
                val initialPercent = ((initialBytes * 100L) / probe.contentLength).toInt().coerceIn(0, 100)
                OfflineDownloadProgressStore.update(applicationContext, sourceId, kind, itemUid,
                    initialBytes, probe.contentLength, plan.format.label,
                    engine = if (useMedia3ForProgressive) "media3_cache" else "range_file",
                    stage = if (useMedia3ForProgressive) "progressive_media3_resume" else "progressive_file_transfer",
                    synchronous = true, speedBytesPerSecond = 0L, etaSeconds = -1L)
                setProgress(workDataOf(KEY_PROGRESS_BYTES to initialBytes, KEY_TOTAL_BYTES to probe.contentLength,
                    KEY_PROGRESS_PERCENT to initialPercent, KEY_PROGRESS_FORMAT to plan.format.label,
                    KEY_SPEED_BYTES_PER_SECOND to 0L, KEY_ETA_SECONDS to -1L))
                runCatching { notifyProgress(title, initialBytes, probe.contentLength, initialPercent, 0L, -1L) }
            }
            DownloadDebugLog.record(applicationContext, "DOWNLOAD_FORMAT_DETECTED",
                "format=${plan.format.label} mime=${plan.mimeType.ifBlank { "unknown" }} ${if (segmentedFormat) "manifestContentLength" else "mediaContentLength"}=${probe.contentLength} manifestDetected=$segmentedFormat storageBudgetChecked=true")

            if (plan.format == OfflineStreamFormat.PROGRESSIVE && !useMedia3ForProgressive) {
                stage = "progressive_file_transfer"
                OfflineDownloadProgressStore.update(applicationContext, sourceId, kind, itemUid,
                    retainedBytes, probe.contentLength, plan.format.label,
                    engine = "range_file", stage = stage, synchronous = true,
                    speedBytesPerSecond = 0L, etaSeconds = -1L)
                DownloadDebugLog.record(applicationContext, "PROGRESSIVE_TRANSFER_SELECTED", "method=range_resumable_single_file")
                try {
                    // Re-request the provider's original media URL and let our own
                    // OkHttp transport follow the 302 to the CDN. This matches the
                    // captured Send Anywhere flow, keeps short-lived redirect URLs
                    // fresh, and lets Network strip credentials on cross-origin hops.
                    // Range/If-Range and Accept-Encoding: identity are retained safely.
                    DownloadDebugLog.record(applicationContext, "HTTP_TRANSFER_STARTED",
                        "engine=range_file format=progressive requestStart=provider_media_url redirectHandling=automatic finalHostWasInspected=true")
                    suspend fun transferProgressiveFile(forceFullResponse: Boolean): Network.DownloadResult =
                        Network.downloadToFile(
                            parsed.url, requestHeaders, source.followRedirects, source.allowInsecureHttp,
                            File(directory, base),
                            expectedEtag = previousProgress?.etag?.takeIf { it.isNotBlank() },
                            expectedLastModified = previousProgress?.lastModified?.takeIf { it.isNotBlank() },
                            forceFullResponseForResume = forceFullResponse,
                            onProgress = { downloaded, total ->
                                updateProgress(title, downloaded, total.takeIf { it > 0L } ?: probe.contentLength, -1, "progressive")
                            },
                            onResumeStatus = { priorBytes, responseCode, rangeStart, rangeTotal, verifiedOverlapBytes ->
                                // Both validator-backed ranges and overlap-verified ranges are
                                // real requests. The overlap count is non-zero only after the
                                // returned bytes matched the tail of the saved partial file.
                                val rangeWasRequested = retainedBytes > 0L && !forceFullResponse
                                val verifiedOverlapResume = responseCode == 206 && verifiedOverlapBytes > 0L &&
                                    rangeStart != null && rangeStart + verifiedOverlapBytes == priorBytes
                                val acceptedRangeResume = responseCode == 206 && rangeWasRequested &&
                                    (rangeStart == priorBytes || verifiedOverlapResume)
                                // For HTTP 200, a null rangeStart is the early callback
                                // before body transfer/prefix verification. A final callback
                                // uses priorBytes when the saved prefix matches, or -1 when
                                // the provider returned a different media object.
                                val fullResponsePrefixCheckPending = responseCode == 200 && rangeStart == null && retainedBytes > 0L
                                val serverIgnoredRange = responseCode == 200 && rangeStart == priorBytes && rangeWasRequested
                                val forcedFullResponse = responseCode == 200 && rangeStart == priorBytes && retainedBytes > 0L && !rangeWasRequested && forceFullResponse
                                val noValidatorFullResponse = responseCode == 200 && rangeStart == priorBytes && retainedBytes > 0L && !rangeWasRequested && !forceFullResponse
                                val sourceChangedDuringResume = responseCode == 200 && rangeStart != null && rangeStart != priorBytes
                                val rejectedRangeForFullRetry = responseCode == 416 ||
                                    (responseCode == 206 && !acceptedRangeResume)
                                val outcome = when {
                                    fullResponsePrefixCheckPending -> "RANGE_200_FULL_RESPONSE_PREFIX_VERIFY_PENDING"
                                    serverIgnoredRange -> "RANGE_UNSUPPORTED_RESTART_FROM_ZERO"
                                    noValidatorFullResponse -> "RANGE_NO_VALIDATOR_FULL_RESPONSE_FROM_ZERO"
                                    forcedFullResponse -> "RANGE_FORCED_FULL_RESPONSE_PREFIX_VERIFIED"
                                    sourceChangedDuringResume -> "RANGE_200_SOURCE_CHANGED_SAFE_RESTART"
                                    verifiedOverlapResume -> "RANGE_RESUME_ACCEPTED_OVERLAP_VERIFIED"
                                    acceptedRangeResume -> "RANGE_RESUME_ACCEPTED"
                                    responseCode == 200 -> "RANGE_200_FULL_RESPONSE_UNCONFIRMED"
                                    responseCode == 416 -> "RANGE_RESUME_REJECTED_FULL_RESPONSE_RETRY"
                                    responseCode == 206 -> "RANGE_START_OR_VALIDATOR_MISMATCH_FULL_RESPONSE_RETRY"
                                    else -> "RANGE_RESUME_UNCONFIRMED"
                                }
                                val explanation = when {
                                    fullResponsePrefixCheckPending -> "fullResponseRestartedFromByteZero=true prefixVerification=pending savedPartialPreservedForPrefixVerification=true rangeWasRequested=$rangeWasRequested"
                                    serverIgnoredRange -> "serverReturnedFullResponseInsteadOf206=true rangeAppendUnsupportedOrIgnored=true prefixMatches=true fullResponseRestartedFromByteZero=true savedPartialPreservedForPrefixVerification=true"
                                    noValidatorFullResponse -> "stableValidatorAvailable=false fullResponseRestartedFromByteZero=true prefixMatches=true savedPartialPreservedForPrefixVerification=true"
                                    forcedFullResponse -> "rangeRejectedBeforeRetry=true fullResponseRestartedFromByteZero=true prefixMatches=true savedPartialPreservedForPrefixVerification=true"
                                    sourceChangedDuringResume -> "sourceChanged=true prefixMatches=false fullResponseRestartedFromByteZero=true savedPartialPreservedForPrefixVerification=true"
                                    verifiedOverlapResume -> "stableValidatorAvailable=false overlapVerifiedBytes=$verifiedOverlapBytes appendFromByte=$priorBytes savedPartialPreserved=true"
                                    responseCode == 416 -> "rangeRejected=true fullResponseRestartedFromByteZero=true savedPartialPreservedForPrefixVerification=true"
                                    responseCode == 206 && !acceptedRangeResume -> "rangeStartOrOverlapMismatch=true fullResponseRestartedFromByteZero=true savedPartialPreservedForPrefixVerification=true"
                                    else -> "previousBytes=$priorBytes httpStatus=$responseCode rangeStart=${rangeStart ?: -1L} rangeTotal=${rangeTotal ?: -1L} overlapVerifiedBytes=$verifiedOverlapBytes"
                                }
                                if (fullResponsePrefixCheckPending || serverIgnoredRange || noValidatorFullResponse || forcedFullResponse || sourceChangedDuringResume || rejectedRangeForFullRetry) {
                                    val notice = when {
                                        fullResponsePrefixCheckPending && rangeWasRequested -> "The provider returned a full HTTP 200 response instead of a partial HTTP 206. It may not honour byte ranges, or the media may have changed. The complete response is being downloaded from byte 0 while the saved partial is protected and checked."
                                        fullResponsePrefixCheckPending -> "No stable file validator is available for safe byte-range resume. The complete response is being downloaded from byte 0 while the saved partial is protected and checked."
                                        serverIgnoredRange -> "The provider returned the complete file instead of a partial byte-range response. The saved prefix matched, so the full response was safely reconciled; this provider may not support byte-range resume."
                                        noValidatorFullResponse -> "The provider supplied no stable file validator and did not complete an overlap-verified range request. The full response was downloaded from byte 0 and its prefix matched the saved partial, so it was safely reconciled."
                                        forcedFullResponse -> "The earlier range response was rejected. The full response was downloaded from byte 0 and its prefix matched the saved partial, so it was safely reconciled."
                                        sourceChangedDuringResume -> "The returned media did not match the saved partial prefix. The source appears to have changed; the old partial was not joined to the new file, and the complete new response is being used."
                                        else -> "The provider rejected or returned an invalid byte range. A complete response is being downloaded from byte 0; the saved partial is protected until verification."
                                    }
                                    OfflineDownloadProgressStore.setResumeNotice(applicationContext, sourceId, kind, itemUid, notice)
                                } else if (acceptedRangeResume) {
                                    // A validator-backed or byte-overlap-verified 206 resumes
                                    // the saved entity; remove any old fallback explanation.
                                    OfflineDownloadProgressStore.setResumeNotice(applicationContext, sourceId, kind, itemUid, "")
                                }
                                DownloadDebugLog.record(applicationContext, outcome,
                                    "previousBytes=$priorBytes httpStatus=$responseCode rangeStart=${rangeStart ?: -1L} rangeTotal=${rangeTotal ?: -1L} overlapVerifiedBytes=$verifiedOverlapBytes $explanation")
                            },
                            onResourceInfo = { etag, lastModified, resourceTotal ->
                                val saved = OfflineDownloadProgressStore.read(applicationContext, sourceId, kind, itemUid)
                                OfflineDownloadProgressStore.update(applicationContext, sourceId, kind, itemUid,
                                    saved?.downloadedBytes ?: retainedBytes,
                                    resourceTotal.takeIf { it > 0L } ?: (saved?.totalBytes ?: probe.contentLength),
                                    saved?.format ?: plan.format.label,
                                    engine = "range_file", stage = "progressive_file_transfer", synchronous = true,
                                    etag = etag, lastModified = lastModified)
                            }
                        )
                    // Network switches (mobile data <-> Wi-Fi) and short drops break the
                    // socket mid-transfer. Reconnect inside this run and continue from
                    // the saved byte with a Range request, instead of failing the job
                    // and waiting for WorkManager's growing back-off.
                    var linkRefreshes = 0
                    suspend fun transferWithReconnect(): Network.DownloadResult {
                        var reconnects = 0
                        while (true) {
                            try {
                                return transferProgressiveFile(forceFullResponse = false)
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (rangeError: Network.RangeResumeRejectedException) {
                                throw rangeError
                            } catch (io: IOException) {
                                // Portal (Stalker) links and some panel tokens are single-use
                                // or short-lived: get a fresh link and continue from the saved byte.
                                val expiredLink = Regex("(?i)HTTP\\s+(401|403|404|410)").containsMatchIn(io.message.orEmpty())
                                if (expiredLink && kind != Kind.LIVE && linkRefreshes < 3 &&
                                    (source.type == SourceType.STALKER || usesXtreamMediaRoute)) {
                                    linkRefreshes++
                                    val fresh = runCatching { CatalogRepository(db).resolve(source, item) }.getOrNull()
                                    if (!fresh.isNullOrBlank()) {
                                        resolvedUrl = fresh
                                        parsed = PlaylistUrls.parse(fresh)
                                        retainedBytes = partialFile.takeIf { it.isFile }?.length()?.coerceAtLeast(0L) ?: 0L
                                        AppLog.record(applicationContext, "DOWNLOAD", "MEDIA_LINK_REFRESHED",
                                            "attempt=$linkRefreshes savedBytes=$retainedBytes reason=http_expired")
                                        continue
                                    }
                                }
                                if (!shouldRetry(io) || reconnects >= MAX_IN_RUN_RECONNECTS || isStopped) throw io
                                reconnects++
                                retainedBytes = partialFile.takeIf { it.isFile }?.length()?.coerceAtLeast(0L) ?: 0L
                                AppLog.record(applicationContext, "DOWNLOAD", "NETWORK_INTERRUPTED_RECONNECTING",
                                    "attempt=$reconnects savedBytes=$retainedBytes cause=${io.javaClass.simpleName}")
                                Network.dropIdleConnections()
                                if (!waitForUsableNetwork(180_000L)) throw io
                                kotlinx.coroutines.delay(minOf(2_000L * reconnects, 15_000L))
                            }
                        }
                    }
                    val result = try {
                        transferWithReconnect()
                    } catch (rangeError: Network.RangeResumeRejectedException) {
                        if (retainedBytes <= 0L) throw rangeError
                        OfflineDownloadProgressStore.setResumeNotice(applicationContext, sourceId, kind, itemUid,
                            "The provider's byte-range response could not be verified (${rangeError.message.orEmpty().take(100)}). A complete response is being downloaded from byte 0; the saved partial is protected until verification.")
                        DownloadDebugLog.record(applicationContext, "RANGE_RESUME_FULL_RESPONSE_RETRY",
                            "retainedBytes=$retainedBytes fullResponseRestartedFromByteZero=true savedPartialPreservedForPrefixVerification=true reason=${rangeError.javaClass.simpleName}")
                        transferProgressiveFile(forceFullResponse = true)
                    }
                    partialFile.delete()
                    val record = baseRecord(source, item, kind).copy(
                        extension = result.file.extension, fileName = result.file.name, bytes = result.bytes,
                        completedAt = System.currentTimeMillis(), storageKind = "FILE", mimeType = result.mimeType
                    )
                    stage = "save_offline_index"
                    OfflineContentStore.save(applicationContext, record)
                    check(OfflineContentStore.find(applicationContext, sourceId, kind, itemUid) != null) {
                        "The media file was written, but the offline library could not verify its saved record"
                    }
                    OfflineDownloadProgressStore.clear(applicationContext, sourceId, kind, itemUid)
                    DownloadDebugLog.record(applicationContext, "DOWNLOAD_SUCCEEDED", "kind=${kind.name} format=progressive bytes=${result.bytes} storedAs=file recordVerified=true")
                    runCatching { notifyFinished(title, success = true) }
                    return Result.success()
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (fileError: Exception) {
                    // The initial retainedBytes snapshot is taken before the transfer.
                    // Refresh it now: a truncated first response may have written a
                    // small but real .part file even when the starting snapshot was 0.
                    // Previously that stale 0 value incorrectly launched a second
                    // provider request through Media3, which often received HTTP 509.
                    retainedBytes = partialFile.takeIf { it.isFile }?.length()?.coerceAtLeast(0L) ?: 0L
                    val latestProgressForFallback = OfflineDownloadProgressStore.read(applicationContext, sourceId, kind, itemUid)
                    val fallbackHasValidator = latestProgressForFallback?.etag?.let { it.isNotBlank() && !it.startsWith("W/", true) } == true ||
                        latestProgressForFallback?.lastModified?.isNotBlank() == true
                    if (!fallbackHasValidator) {
                        DownloadDebugLog.record(applicationContext, "DIRECT_RESUME_RETRY_NO_VALIDATOR",
                            "retainedBytes=$retainedBytes partialPreserved=true reason=${fileError.javaClass.simpleName} nextAttempt=full_response_prefix_verify")
                        throw fileError
                    }
                    if (isTruncatedTransfer(fileError)) {
                        DownloadDebugLog.record(applicationContext, "TRUNCATED_TRANSFER_RETRY",
                            "partialBytes=$retainedBytes validatorPresent=$fallbackHasValidator immediateMedia3Fallback=false nextAttempt=workmanager_retry")
                        throw fileError
                    }
                    if (!canFallbackToMedia3(fileError)) throw fileError
                    DownloadDebugLog.record(applicationContext, "HTTP_TRANSFER_FAILED", "engine=range_file stage=progressive_file_transfer fallbackEligible=${canFallbackToMedia3(fileError)}")
                    DownloadDebugLog.recordFailure(applicationContext, "progressive_file_transfer", fileError)
                    DownloadDebugLog.record(applicationContext, "PROGRESSIVE_FALLBACK", "from=range_resumable_file to=media3_cache reason=${fileError.javaClass.simpleName}")
                    stage = "progressive_media3_fallback"
                    // Cache fallback uses persistent range/segment state. If a stable
                    // validator exists, seed the completed file prefix under the exact
                    // ProgressiveDownloader cache key so its first byte is the resume
                    // offset. Media3's OkHttp source skips that prefix when the CDN
                    // ignores Range; the interceptor validates the response entity first.
                    val cacheBytesBeforeFallback = OfflineMediaCache.cachedBytes(applicationContext, cacheId)
                    if (probe.contentLength > 0L) {
                        // Reserve the new cache copy. A partial-file prefix may be seeded
                        // first; that extra temporary copy is separately budget-checked.
                        OfflineStorageBudget.checkBeforeStart(applicationContext,
                            (probe.contentLength - cacheBytesBeforeFallback).coerceAtLeast(0L))
                    }
                    val latestProgress = OfflineDownloadProgressStore.read(applicationContext, sourceId, kind, itemUid)
                    val resumeValidator = latestProgress?.etag?.takeIf { it.isNotBlank() && !it.startsWith("W/", true) }
                        ?: latestProgress?.lastModified?.takeIf { it.isNotBlank() }
                    var cacheBytesForFallback = cacheBytesBeforeFallback
                    if (cacheBytesForFallback == 0L && retainedBytes > 0L && resumeValidator != null && partialFile.isFile) {
                        OfflineStorageBudget.checkBeforeStart(applicationContext, retainedBytes)
                        val seeded = OfflineMediaCache.seedProgressivePartial(applicationContext, cacheId, partialFile)
                        cacheBytesForFallback = OfflineMediaCache.cachedBytes(applicationContext, cacheId)
                        check(seeded == retainedBytes && cacheBytesForFallback >= retainedBytes) {
                            "The saved partial download could not be verified in the persistent cache"
                        }
                        // The cache commit is durable and its byte prefix has been
                        // verified. The staging copy can now be removed safely.
                        check(partialFile.delete() || !partialFile.exists()) {
                            "The partial cache was saved, but its temporary file could not be removed"
                        }
                        DownloadDebugLog.record(applicationContext, "PARTIAL_PREFIX_SEEDED",
                            "bytes=$seeded validatorPresent=true cachePrefixVerified=true")
                    } else if (cacheBytesForFallback == 0L && retainedBytes > 0L) {
                        DownloadDebugLog.record(applicationContext, "PARTIAL_PREFIX_NOT_SEEDED",
                            "retainedBytes=$retainedBytes reason=stable_validator_unavailable partialFilePreserved=true")
                    }
                    OfflineDownloadProgressStore.update(applicationContext, sourceId, kind, itemUid,
                        cacheBytesForFallback, probe.contentLength, plan.format.label,
                        engine = "media3_cache", stage = "progressive_media3_fallback", synchronous = true,
                        speedBytesPerSecond = 0L, etaSeconds = -1L)
                    val cachedBytes = try {
                        downloadIntoCache(cacheId, plan, source.server, probe.effectiveHeaders,
                            source.followRedirects, source.allowInsecureHttp, title, resumeValidator)
                    } catch (failure: Exception) {
                        if (resetCacheAfterChangedSource(failure, cacheId, sourceId, kind, itemUid,
                                plan.format.label, probe.contentLength, partialFile)) {
                            runCatching { setProgress(workDataOf(KEY_PROGRESS_BYTES to 0L,
                                KEY_TOTAL_BYTES to probe.contentLength, KEY_PROGRESS_PERCENT to 0,
                                KEY_PROGRESS_FORMAT to plan.format.label, KEY_SPEED_BYTES_PER_SECOND to 0L,
                                KEY_ETA_SECONDS to -1L)) }
                            return Result.retry()
                        }
                        throw failure
                    }
                    partialFile.delete()
                    saveCacheRecord(source, item, kind, cacheId, plan, cachedBytes)
                    check(OfflineContentStore.find(applicationContext, sourceId, kind, itemUid) != null) {
                        "Media3 finished, but the offline cache record could not be verified"
                    }
                    OfflineDownloadProgressStore.clear(applicationContext, sourceId, kind, itemUid)
                    DownloadDebugLog.record(applicationContext, "PROGRESSIVE_FALLBACK_COMPLETE", "bytes=$cachedBytes storedAs=media3_cache")
                    runCatching { notifyFinished(title, success = true) }
                    return Result.success()
                }
            }

            stage = if (plan.format == OfflineStreamFormat.PROGRESSIVE) "progressive_media3_resume" else "segmented_media3_download"
            val initialCacheBytes = if (plan.format == OfflineStreamFormat.PROGRESSIVE) cachedBefore else OfflineMediaCache.cachedBytes(applicationContext, cacheId)
            OfflineDownloadProgressStore.update(applicationContext, sourceId, kind, itemUid,
                initialCacheBytes, if (plan.format == OfflineStreamFormat.PROGRESSIVE) probe.contentLength else 0L, plan.format.label,
                engine = "media3_cache", stage = stage, synchronous = true,
                clearTotal = plan.format != OfflineStreamFormat.PROGRESSIVE,
                speedBytesPerSecond = 0L, etaSeconds = -1L)
            if (plan.format != OfflineStreamFormat.PROGRESSIVE) {
                setProgress(workDataOf(KEY_PROGRESS_BYTES to initialCacheBytes, KEY_TOTAL_BYTES to 0L,
                    KEY_PROGRESS_PERCENT to -1, KEY_PROGRESS_FORMAT to plan.format.label,
                    KEY_SPEED_BYTES_PER_SECOND to 0L, KEY_ETA_SECONDS to -1L))
            }
            DownloadDebugLog.record(applicationContext, "SEGMENTED_DOWNLOAD_SELECTED", "format=${plan.format.label} engine=Media3 provider=${source.type.name} resume=$useMedia3ForProgressive")
            val segmentedCacheId = cacheId
            val cacheResumeValidator = if (plan.format == OfflineStreamFormat.PROGRESSIVE) {
                previousProgress?.etag?.takeIf { it.isNotBlank() && !it.startsWith("W/", true) }
                    ?: previousProgress?.lastModified?.takeIf { it.isNotBlank() }
            } else null
            val bytes = try {
                downloadIntoCache(
                    segmentedCacheId, plan, source.server, probe.effectiveHeaders,
                    source.followRedirects, source.allowInsecureHttp, title, cacheResumeValidator
                )
            } catch (failure: Exception) {
                if (resetCacheAfterChangedSource(failure, segmentedCacheId, sourceId, kind, itemUid,
                        plan.format.label, probe.contentLength, partialFile)) {
                    runCatching { setProgress(workDataOf(KEY_PROGRESS_BYTES to 0L,
                        KEY_TOTAL_BYTES to probe.contentLength, KEY_PROGRESS_PERCENT to 0,
                        KEY_PROGRESS_FORMAT to plan.format.label, KEY_SPEED_BYTES_PER_SECOND to 0L,
                        KEY_ETA_SECONDS to -1L)) }
                    return Result.retry()
                }
                throw failure
            }
            stage = "save_offline_index"
            saveCacheRecord(source, item, kind, segmentedCacheId, plan, bytes)
            check(OfflineContentStore.find(applicationContext, sourceId, kind, itemUid) != null) {
                "The Media3 cache has data, but the offline library could not verify its saved record"
            }
            partialFile.delete()
            OfflineDownloadProgressStore.clear(applicationContext, sourceId, kind, itemUid)
            DownloadDebugLog.record(applicationContext, "DOWNLOAD_SUCCEEDED", "kind=${kind.name} format=${plan.format.label} bytes=$bytes storedAs=media3_cache recordVerified=true")
            runCatching { notifyFinished(title, success = true) }
            Result.success()
        } catch (cancel: CancellationException) {
            DownloadDebugLog.record(applicationContext, "DOWNLOAD_CANCELLED", "stage=$stage resumablePartialDataPreserved=true")
            throw cancel
        } catch (error: Exception) {
            if (stage.contains("transfer", ignoreCase = true) || stage.contains("download", ignoreCase = true) || stage == "progressive_media3_fallback") {
                DownloadDebugLog.record(applicationContext, "HTTP_TRANSFER_FAILED", "stage=$stage errorType=${error.javaClass.simpleName}")
            }
            DownloadDebugLog.recordFailure(applicationContext, stage, error)
            val safeMessage = DownloadDebugLog.userFacingError(error)
            val retry = shouldRetry(error) && runAttemptCount < MAX_NETWORK_RETRIES
            // Only tell the user it failed when it will not be retried automatically.
            if (!retry) runCatching { notifyFinished(title, success = false, detail = safeMessage) }
            DownloadDebugLog.record(applicationContext, "DOWNLOAD_RETRY_DECISION", "retry=$retry attempt=${runAttemptCount + 1} maxAttempts=$MAX_NETWORK_RETRIES")
            if (retry) Result.retry()
            else Result.failure(workDataOf(KEY_ERROR to safeMessage, KEY_DIAGNOSTIC to "See Settings > App log"))
        }
    }

    @OptIn(UnstableApi::class)
    private suspend fun downloadIntoCache(
        cacheId: String,
        plan: OfflineStreamPlan,
        sourceServer: String,
        headers: Map<String, String>,
        followRedirects: Boolean,
        allowInsecureHttp: Boolean,
        title: String,
        resumeValidator: String? = null
    ): Long {
        val lastLoggedPercent = AtomicInteger(-2)
        DownloadDebugLog.record(applicationContext, "HTTP_TRANSFER_STARTED",
            "engine=media3_cache format=${plan.format.label} cacheIdPresent=${cacheId.isNotBlank()}")
        return SegmentedMediaDownloader.download(
            applicationContext, cacheId, plan, sourceServer, headers,
            followRedirects, allowInsecureHttp,
            stopRequested = {
                val sid = inputData.getLong(KEY_SOURCE, -1L)
                val k = runCatching { Kind.valueOf(inputData.getString(KEY_KIND).orEmpty()) }.getOrDefault(Kind.MOVIE)
                val u = inputData.getString(KEY_UID).orEmpty()
                OfflineDownloadManager.isCancelled(applicationContext, sid, k, u) ||
                    OfflineDownloadManager.isPaused(applicationContext, sid, k, u)
            },
            onProgress = { contentLength, bytesDownloaded, percentDownloaded ->
            val wholeResource = plan.format == OfflineStreamFormat.PROGRESSIVE
            // For HLS/DASH/SmoothStreaming, SegmentDownloader's contentLength can
            // refer to a tiny manifest (e.g. 418 bytes), not the aggregate media.
            // Do not publish a percentage for segmented presentations.
            val reportedTotal = if (wholeResource)
                contentLength.takeIf { it > 0L } ?: plan.probe.contentLength.takeIf { it > 0L } ?: 0L
                else 0L
            val percent = if (reportedTotal > 0L)
                ((bytesDownloaded.coerceAtLeast(0L) * 100L) / reportedTotal).toInt().coerceIn(0, 100) else -1
            val force = wholeResource && (percent >= 100 || reportedTotal > 0L && bytesDownloaded >= reportedTotal)
            val rate = downloadRateEstimator.sample(bytesDownloaded, reportedTotal, SystemClock.elapsedRealtime())
            if (shouldPublishProgress(bytesDownloaded, force)) {
                val total = reportedTotal.coerceAtLeast(0L)
                OfflineDownloadProgressStore.update(applicationContext,
                    inputData.getLong(KEY_SOURCE, -1L),
                    runCatching { Kind.valueOf(inputData.getString(KEY_KIND).orEmpty()) }.getOrDefault(Kind.MOVIE),
                    inputData.getString(KEY_UID).orEmpty(), bytesDownloaded, total, plan.format.label,
                    engine = "media3_cache",
                    stage = if (wholeResource) "progressive_media3_transfer" else "segmented_media3_transfer",
                    clearTotal = !wholeResource, speedBytesPerSecond = rate.bytesPerSecond, etaSeconds = rate.etaSeconds)
                // Downloader.ProgressListener is synchronous/non-suspending. Persist a
                // throttled WorkManager snapshot without blocking every segment callback.
                val progressWrite = runCatching {
                    runBlocking(Dispatchers.IO) {
                        setProgress(workDataOf(
                            KEY_PROGRESS_BYTES to bytesDownloaded,
                            KEY_TOTAL_BYTES to total,
                            KEY_PROGRESS_PERCENT to percent,
                            KEY_PROGRESS_FORMAT to plan.format.label,
                            KEY_SPEED_BYTES_PER_SECOND to rate.bytesPerSecond,
                            KEY_ETA_SECONDS to rate.etaSeconds
                        ))
                    }
                }
                if (progressWrite.isFailure) {
                    DownloadDebugLog.record(applicationContext, "WORKMANAGER_PROGRESS_WRITE_FAILED",
                        "engine=media3_cache errorType=${progressWrite.exceptionOrNull()?.javaClass?.simpleName ?: "unknown"} localSnapshotPreserved=true")
                }
                runCatching { notifyProgress(title, bytesDownloaded, total, percent, rate.bytesPerSecond, rate.etaSeconds) }
                val now = SystemClock.elapsedRealtime()
                val changedPercent = percent >= 0 && lastLoggedPercent.getAndSet(percent) != percent
                val lastLog = lastProgressLogAtMs.get()
                if (changedPercent || now - lastLog >= 15_000L) {
                    lastProgressLogAtMs.set(now)
                    DownloadDebugLog.record(applicationContext, "SEGMENT_PROGRESS",
                        "format=${plan.format.label} downloadedBytes=$bytesDownloaded ${if (wholeResource) "mediaContentLength" else "wholeResourceLength"}=$total percent=$percent")
                }
            }
        }, resumeValidator = resumeValidator)
    }

    @OptIn(UnstableApi::class)
    private fun saveCacheRecord(source: Source, item: MediaEntry, kind: Kind, cacheId: String, plan: OfflineStreamPlan, bytes: Long) {
        require(bytes > 0L && OfflineMediaCache.cachedBytes(applicationContext, cacheId) > 0L) {
            "The Media3 cache contains no durable media bytes; refusing to register an empty offline item"
        }
        val encrypted = SegmentedMediaDownloader.encryptedPlaybackInfo(
            plan.probe.finalUrl, plan.probe.effectiveHeaders, plan.mimeType
        )
        val extension = when (plan.format) {
            OfflineStreamFormat.HLS -> "m3u8"
            OfflineStreamFormat.DASH -> "mpd"
            OfflineStreamFormat.SMOOTH_STREAMING -> "ism"
            OfflineStreamFormat.PROGRESSIVE -> "media"
        }
        val record = baseRecord(source, item, kind).copy(
            extension = extension, fileName = "", bytes = bytes,
            completedAt = System.currentTimeMillis(), storageKind = "CACHE",
            cacheId = cacheId, encryptedPlaybackInfo = encrypted, mimeType = plan.mimeType,
            cacheKeyMode = if (plan.format == OfflineStreamFormat.PROGRESSIVE) "custom" else "uri"
        )
        OfflineContentStore.save(applicationContext, record)
    }

    private fun baseRecord(source: Source, item: MediaEntry, kind: Kind): OfflineRecord {
        val parentKey = inputData.getString(KEY_PARENT_ID).orEmpty().ifBlank { item.parentId }
        return OfflineRecord(
            sourceId = source.id, sourceName = source.name, id = item.id, uid = item.uid, kind = kind,
            title = item.name, categoryId = item.categoryId, categoryName = item.categoryName,
            artwork = item.artwork, extension = item.extension.orEmpty(),
            parentSeriesKey = parentKey,
            parentSeriesTitle = inputData.getString(KEY_PARENT_TITLE).orEmpty(),
            parentSeriesArtwork = inputData.getString(KEY_PARENT_ART).orEmpty(),
            fileName = "", bytes = 0L, completedAt = 0L
        )
    }

    /** A changed entity invalidates every cached prefix. Clear only this title's
     * cache namespace and validator, then let WorkManager perform one clean retry.
     * Retrying the stale spans repeatedly would loop forever; retaining them would
     * risk publishing a corrupted offline file.
     */
    @OptIn(UnstableApi::class)
    private fun resetCacheAfterChangedSource(
        error: Exception,
        cacheId: String,
        sourceId: Long,
        kind: Kind,
        uid: String,
        format: String,
        knownTotal: Long,
        partialFile: File
    ): Boolean {
        val message = generateSequence<Throwable>(error) { it.cause }
            .joinToString(" ") { it.message.orEmpty() }
        if (!message.contains("media source changed while resuming", true)) return false
        OfflineMediaCache.remove(applicationContext, cacheId)
        partialFile.delete()
        OfflineDownloadProgressStore.update(applicationContext, sourceId, kind, uid,
            0L, knownTotal.coerceAtLeast(0L), format,
            engine = "media3_cache", stage = "source_changed_restart", synchronous = true,
            speedBytesPerSecond = 0L, etaSeconds = -1L, etag = "", lastModified = "")
        DownloadDebugLog.record(applicationContext, "RESUME_SOURCE_CHANGED_RESET",
            "cacheNamespaceCleared=true partialDeleted=true validatorsCleared=true nextAttemptStartsAtZero=true")
        return true
    }

    /** Waits until Android reports a connected network that allows this download. */
    private suspend fun waitForUsableNetwork(maxWaitMs: Long): Boolean {
        val cm = applicationContext.getSystemService(android.net.ConnectivityManager::class.java) ?: return true
        val deadline = SystemClock.elapsedRealtime() + maxWaitMs
        while (SystemClock.elapsedRealtime() < deadline && !isStopped) {
            val caps = runCatching { cm.getNetworkCapabilities(cm.activeNetwork) }.getOrNull()
            val online = caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            val allowed = !FeaturePreferences.downloadWifiOnly(applicationContext) ||
                caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
            if (online && allowed) return true
            kotlinx.coroutines.delay(2_000L)
        }
        return false
    }

    private fun isTruncatedTransfer(error: Exception): Boolean {
        val causes = generateSequence<Throwable>(error) { it.cause }.toList()
        val message = causes.joinToString(" ") { it.message.orEmpty() }
        return causes.any { it is java.net.ProtocolException } ||
            message.contains("unexpected end of stream", true) ||
            message.contains("unexpected EOF", true) ||
            message.contains("end of stream", true)
    }

    private fun canFallbackToMedia3(error: Exception): Boolean {
        val message = generateSequence<Throwable>(error) { it.cause }.joinToString(" ") { it.message.orEmpty() }
        // A CDN truncation is a transport interruption, not a media-format failure.
        // Do not immediately request the entire stream again with a second engine;
        // keep the verified partial and let WorkManager retry with its backoff.
        if (isTruncatedTransfer(error)) return false
        // A server/CDN throttle or transient HTTP failure is not a format problem.
        // Replaying the same URL immediately through Media3 can double the request
        // and turn a recoverable transfer interruption into provider HTTP 509.
        val httpStatus = Regex("(?:HTTP\\s+|Response code:\\s*)(\\d{3})", RegexOption.IGNORE_CASE)
            .find(message)?.groupValues?.getOrNull(1)?.toIntOrNull()
        if (httpStatus in setOf(429, 500, 502, 503, 504, 509)) return false
        if (message.contains("HTTP 401", true) || message.contains("HTTP 403", true) ||
            message.contains("HTTP 404", true) || message.contains("20 GB", true) ||
            message.contains("offline library storage limit", true) || message.contains("free device storage", true) ||
            message.contains("device storage is running low", true) ||
            message.contains("web page", true) || message.contains("IPTV playlist", true) ||
            message.contains("not a media", true) || message.contains("DRM", true)) return false
        return error is IOException
    }

    private fun shouldRetry(error: Exception): Boolean {
        val message = generateSequence<Throwable>(error) { it.cause }.joinToString(" ") { it.message.orEmpty() }
        if (message.contains("20 GB", true) || message.contains("offline library storage limit", true) ||
            message.contains("free device storage", true) || message.contains("device storage is running low", true) ||
            message.contains("authentication", true) || message.contains("HTTP 401", true) || message.contains("HTTP 403", true) ||
            message.contains("HTTP 404", true) || message.contains("DRM", true) ||
            message.contains("IPTV playlist", true)) return false
        if (error is IOException) {
            val status = Regex("(?:HTTP\\s+|Response code:\\s*)(\\d{3})", RegexOption.IGNORE_CASE)
                .find(message)?.groupValues?.getOrNull(1)?.toIntOrNull()
            // HTTP 509 is used by some IPTV CDNs for bandwidth limits. Retry only
            // through WorkManager backoff, never via an immediate second transfer.
            return status == null || status in setOf(408, 416, 425, 429, 500, 502, 503, 504, 509)
        }
        return false
    }

    private fun shouldPublishProgress(downloadedBytes: Long, force: Boolean = false): Boolean {
        if (force) {
            lastProgressPublishAtMs.set(SystemClock.elapsedRealtime())
            lastProgressPublishBytes.set(downloadedBytes.coerceAtLeast(0L))
            return true
        }
        val now = SystemClock.elapsedRealtime()
        val previousAt = lastProgressPublishAtMs.get()
        val previousBytes = lastProgressPublishBytes.get()
        if (now - previousAt < 900L && downloadedBytes - previousBytes < 16L * 1024L * 1024L) return false
        lastProgressPublishAtMs.set(now)
        lastProgressPublishBytes.set(downloadedBytes.coerceAtLeast(0L))
        return true
    }

    private suspend fun updateProgress(title: String, downloaded: Long, total: Long, percent: Int, format: String) {
        val sourceId = inputData.getLong(KEY_SOURCE, -1L)
        val kind = runCatching { Kind.valueOf(inputData.getString(KEY_KIND).orEmpty()) }.getOrDefault(Kind.MOVIE)
        val uid = inputData.getString(KEY_UID).orEmpty()
        // Cancelled by the user: stop the transfer now (nothing more is written).
        if (OfflineDownloadManager.isCancelled(applicationContext, sourceId, kind, uid))
            throw CancellationException("Download cancelled by the user")
        // Paused: stop too (the part already saved stays, Resume carries on from it).
        if (OfflineDownloadManager.isPaused(applicationContext, sourceId, kind, uid))
            throw CancellationException("Download paused by the user")
        val previousTotal = OfflineDownloadProgressStore.read(applicationContext, sourceId, kind, uid)?.totalBytes ?: 0L
        // Keep the size discovered by inspectStreamFormat when the transfer response
        // omits Content-Length. The UI/notification must not revert to an indeterminate
        // bar merely because a provider's redirected CDN response omitted the header.
        val safeTotal = total.takeIf { it > 0L } ?: previousTotal
        val force = safeTotal > 0L && downloaded >= safeTotal
        if (!shouldPublishProgress(downloaded, force)) return
        val now = SystemClock.elapsedRealtime()
        val lastStorageCheck = lastStorageCheckAtMs.get()
        if (now - lastStorageCheck >= 10_000L && lastStorageCheckAtMs.compareAndSet(lastStorageCheck, now)) {
            OfflineStorageBudget.checkDuringTransfer(applicationContext)
        }
        val safePercent = if (safeTotal > 0L) ((downloaded.coerceAtLeast(0L) * 100L) / safeTotal).toInt().coerceIn(0, 100) else percent
        val rate = downloadRateEstimator.sample(downloaded, safeTotal, now)
        OfflineDownloadProgressStore.update(applicationContext, sourceId, kind, uid, downloaded, safeTotal, format,
            engine = "range_file", stage = "progressive_file_transfer", speedBytesPerSecond = rate.bytesPerSecond, etaSeconds = rate.etaSeconds)
        // WorkManager progress drives observers; the local mirror backs up the UI if
        // WorkInfo delivery is delayed while this long-running worker is active.
        runCatching {
            setProgress(workDataOf(KEY_PROGRESS_BYTES to downloaded, KEY_TOTAL_BYTES to safeTotal,
                KEY_PROGRESS_PERCENT to safePercent, KEY_PROGRESS_FORMAT to format,
            KEY_SPEED_BYTES_PER_SECOND to rate.bytesPerSecond, KEY_ETA_SECONDS to rate.etaSeconds))
        }.onFailure {
            DownloadDebugLog.record(applicationContext, "WORKMANAGER_PROGRESS_WRITE_FAILED",
                "engine=range_file errorType=${it.javaClass.simpleName} localSnapshotPreserved=true")
        }
        runCatching { notifyProgress(title, downloaded, safeTotal, safePercent, rate.bytesPerSecond, rate.etaSeconds) }
        val lastLog = lastProgressLogAtMs.get()
        if (now - lastLog >= 15_000L) {
            lastProgressLogAtMs.set(now)
            DownloadDebugLog.record(applicationContext, "FILE_PROGRESS",
                "format=$format downloadedBytes=$downloaded contentLength=$safeTotal percent=$safePercent")
        }
    }

    private fun notifyFinished(title: String, success: Boolean, detail: String = "") {
        val channelId = "offline_downloads"
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(channelId) == null) {
            manager.createNotificationChannel(NotificationChannel(channelId, "Offline downloads", NotificationManager.IMPORTANCE_LOW))
        }
        val message = if (success) "Saved and ready to watch offline" else detail.ifBlank { "Download failed" }
        val notification = NotificationCompat.Builder(applicationContext, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(if (success) "Download complete" else "Download failed")
            .setContentText("$title · $message")
            .setOngoing(false).setAutoCancel(true)
            .setContentIntent(downloadsPendingIntent()).setPriority(NotificationCompat.PRIORITY_LOW).build()
        manager.notify((id.hashCode() and 0x7fffffff).coerceAtLeast(1), notification)
    }

    private fun notifyProgress(
        title: String, downloaded: Long, total: Long, percentOverride: Int = -1,
        speedBytesPerSecond: Long = 0L, etaSeconds: Long = -1L
    ) {
        val channelId = "offline_downloads"
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(channelId) == null) {
            manager.createNotificationChannel(NotificationChannel(channelId, "Offline downloads", NotificationManager.IMPORTANCE_LOW))
        }
        val percent = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else percentOverride
        val speedText = if (speedBytesPerSecond > 0L) " · ${formatBytes(speedBytesPerSecond)}/s" else " · measuring speed"
        val etaText = if (etaSeconds >= 0L) " · ${formatDuration(etaSeconds)} left" else ""
        val progressText = when {
            total > 0L && percent >= 0 -> "$title · ${formatBytes(downloaded)} / ${formatBytes(total)} · $percent%$speedText$etaText"
            downloaded > 0L -> "$title · ${formatBytes(downloaded)} downloaded · total size unknown$speedText"
            else -> "$title · connecting to provider"
        }
        val notification = NotificationCompat.Builder(applicationContext, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Downloading")
            .setContentText(progressText)
            .setProgress(100, percent.coerceAtLeast(0), percent < 0)
            .setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(downloadsPendingIntent()).setPriority(NotificationCompat.PRIORITY_LOW).build()
        manager.notify(notificationId(), notification)
    }

    private fun formatDuration(seconds: Long): String {
        val safe = seconds.coerceAtLeast(0L)
        val hours = safe / 3600L
        val minutes = (safe % 3600L) / 60L
        val secs = safe % 60L
        return when {
            hours > 0L -> String.format(java.util.Locale.ROOT, "%dh %02dm", hours, minutes)
            minutes > 0L -> String.format(java.util.Locale.ROOT, "%dm %02ds", minutes, secs)
            else -> "${secs}s"
        }
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1024L * 1024L * 1024L -> String.format(java.util.Locale.ROOT, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
        bytes >= 1024L * 1024L -> String.format(java.util.Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format(java.util.Locale.ROOT, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    private fun downloadsPendingIntent(): PendingIntent {
        val intent = Intent(applicationContext, DownloadsActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
        return PendingIntent.getActivity(applicationContext, 4701, intent, flags)
    }

    private fun notificationId(): Int = (id.hashCode() and 0x7fffffff).coerceAtLeast(1)

    private fun foregroundInfo(title: String): ForegroundInfo {
        val channelId = "offline_downloads"
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(channelId) == null) {
            manager.createNotificationChannel(NotificationChannel(channelId, "Offline downloads", NotificationManager.IMPORTANCE_LOW))
        }
        val notification = NotificationCompat.Builder(applicationContext, channelId)
            .setSmallIcon(R.mipmap.ic_launcher).setContentTitle("Downloading for offline viewing")
            .setContentText(title).setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(downloadsPendingIntent()).setPriority(NotificationCompat.PRIORITY_LOW).build()
        val notificationId = notificationId()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(notificationId, notification)
    }

    companion object {
        private val DOWNLOAD_MUTEX = Mutex()
        const val KEY_SOURCE = "sourceId"
        const val KEY_UID = "itemUid"
        const val KEY_KIND = "kind"
        const val KEY_TITLE = "title"
        const val KEY_PARENT_ID = "parentSeriesId"
        const val KEY_PARENT_TITLE = "parentSeriesTitle"
        const val KEY_PARENT_ART = "parentSeriesArtwork"
        const val KEY_ERROR = "error"
        const val KEY_PROGRESS_BYTES = "progressBytes"
        const val KEY_TOTAL_BYTES = "totalBytes"
        const val KEY_PROGRESS_PERCENT = "progressPercent"
        const val KEY_PROGRESS_FORMAT = "progressFormat"
        const val KEY_SPEED_BYTES_PER_SECOND = "speedBytesPerSecond"
        const val KEY_ETA_SECONDS = "etaSeconds"
        const val KEY_CREATED_AT = "createdAt"
        const val KEY_DIAGNOSTIC = "diagnostic"
        private const val MAX_NETWORK_RETRIES = 25
        private const val MAX_IN_RUN_RECONNECTS = 40
    }
}

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$src = Join-Path $root 'app\src\main\java\com\techgorb\iptv\nativeapp'
function ReadSource([string]$relative) { [System.IO.File]::ReadAllText((Join-Path $src $relative), [System.Text.Encoding]::UTF8) }
function ReadProject([string]$relative) { [System.IO.File]::ReadAllText((Join-Path $root $relative), [System.Text.Encoding]::UTF8) }
function GetSourceBlock([string]$text, [string]$startToken, [string]$endToken) {
    $start = $text.IndexOf($startToken, [System.StringComparison]::Ordinal)
    if ($start -lt 0) { return '' }
    $end = $text.IndexOf($endToken, $start + $startToken.Length, [System.StringComparison]::Ordinal)
    if ($end -le $start) { return '' }
    return $text.Substring($start, $end - $start)
}
$problems = [System.Collections.Generic.List[string]]::new()
$settingsRefreshSubtitleCheck = Join-Path $root 'tests\check-0.10.68-mobile-settings-refresh-subtitle-ui.py'
if (-not (Test-Path -LiteralPath $settingsRefreshSubtitleCheck)) { $problems.Add('0.10.68 categorized settings / refresh / compact subtitle UI regression test is missing.') }
$preflightContractCheck = Join-Path $root 'tests\check-0.10.80-phone-preflight-contract.py'
$providerRoutingCheck = Join-Path $root 'tests\check-0.10.82-provider-routing.py'
$providerRoutingWindowsCheck = Join-Path $root 'tests\check-0.10.82-provider-routing.ps1'
if (-not (Test-Path -LiteralPath $providerRoutingWindowsCheck)) { $problems.Add('R4.16 Windows PowerShell multi-source provider preflight is missing.') }
$basicAuthJvmTest = Join-Path $root 'tests\run-provider-basic-auth-policy-tests.sh'
if (-not (Test-Path -LiteralPath $basicAuthJvmTest)) { $problems.Add('M3U URL user-info Basic-auth policy JVM regression test is missing.') }
if (-not (Test-Path -LiteralPath $providerRoutingCheck)) { $problems.Add('R4.16 multi-source provider routing regression test is missing.') }
if (-not (Test-Path -LiteralPath $preflightContractCheck)) { $problems.Add('0.10.80 PowerShell stage-7 preflight consistency regression test is missing.') }
$player = ReadSource 'ui\MobilePlayerActivity.kt'
$mobilePlayer = ReadSource 'ui\MobilePlayerActivity.kt'
$gradle = ReadProject 'app\build.gradle.kts'
$onStopStart = $player.IndexOf('override fun onStop()', [System.StringComparison]::Ordinal)
$onStop = if ($onStopStart -ge 0) { $player.Substring($onStopStart) } else { '' }
if ($onStopStart -lt 0) { $problems.Add('MobilePlayerActivity.onStop() was not found; background playback handoff cannot be verified.') }
if ($player -notmatch 'PlaybackKeepAliveService\.start\(this@MobilePlayerActivity, active\)') { $problems.Add('Playback service is not started from the foreground player Activity.') }
if ($onStop -match 'PlaybackKeepAliveService\.start\(') { $problems.Add('onStop must not start a foreground service after backgrounding.') }
if ($onStop -notmatch 'backgroundServiceStarted' -or $onStop -match 'active\.isPlaying') { $problems.Add('Background handoff must require the already-started service and tolerate BUFFERING.') }
$manifest = ReadProject 'app\src\main\AndroidManifest.xml'
if ($manifest -notmatch 'android:name="\.ui\.PlaybackKeepAliveService"[^>]*android:foregroundServiceType="mediaPlayback"') { $problems.Add('Playback foreground service manifest type is missing.') }
if ($manifest -notmatch 'android.permission.WAKE_LOCK') { $problems.Add('WAKE_LOCK permission is missing.') }
$factory = ReadSource 'provider\IptvPlaybackFactory.kt'
$service = ReadSource 'ui\PlaybackKeepAliveService.kt'
$recovery = ReadSource 'ui\PlaybackRecoveryManager.kt'
$sourceMediaResolver = ReadSource 'provider\SourceMediaResolver.kt'
$providerRefreshRetryPolicy = ReadSource 'provider\ProviderRefreshRetryPolicy.kt'
# Keep the Media3 custom cache key inside the recovery owner. Provider URL refresh
# rebuilds must reuse the exact key used by the initial MediaItem; otherwise
# progressive offline playback and online cached VOD can silently miss the cache.
if ($recovery -notmatch 'var\s+cacheKey\s*:\s*String' -or
    $recovery -notmatch 'cacheKey\s*:\s*String\s*=\s*""' -or
    $recovery -notmatch 'State\(appContext,\s*player,\s*source,\s*item,\s*url,\s*mimeType,\s*offline,\s*cacheBackedOffline,\s*cacheKey\)' -or
    $recovery -notmatch 'if \(cacheKey\.isNotBlank\(\)\) existing\.cacheKey = cacheKey' -or
    $recovery -notmatch 'state\.cacheKey') {
    $problems.Add('Media3 recovery must retain the custom cache key in State and reuse it on provider URL refresh; cache identity must not be lost.')
}
$streamCache = ReadSource 'data\PlaybackStreamCache.kt'
$navigation = ReadSource 'ui\MobileNavigation.kt'
$diagnostics = ReadSource 'ui\PlaybackDiagnostics.kt'
$unifiedPlayerChrome = ReadSource 'ui\UnifiedPlayerChrome.kt'
$playerActionSheet = ReadSource 'ui\PlayerActionSheet.kt'
$playerRuntime = ReadSource 'ui\PlayerBackgroundRuntime.kt'
$vlcActivity = ReadSource 'ui\VlcFallbackActivity.kt'
$subtitleClient = ReadSource 'data\OpenSubtitlesClient.kt'
$settingsMobile = ReadSource 'ui\MobileSettingsActivity.kt'
$backgroundPreferences = ReadSource 'data\BackgroundPlaybackPreferences.kt'
$autoNextResolver = ReadSource 'ui\AutoNextEpisodeResolver.kt'
$seasonOrder = ReadSource 'ui\SeasonEpisodeOrder.kt'
$tvPreferences = ReadSource 'ui\TvPreferences.kt'
$settingsBackup = ReadSource 'ui\SettingsBackup.kt'
$carMetadata = ReadSource 'ui\CarMediaMetadata.kt'
$seriesDatabase = ReadSource 'data\TvDatabase.kt'
$textViewImportRegression = Join-Path $root 'tests\check-0.10.80-kotlin-imports.py'
$sourceManagerMobile = ReadSource 'ui\MobileSourceManagerActivity.kt'
$refreshWorker = ReadSource 'data\SourceRefreshWorker.kt'
# 0.10.68: keep the compact subtitle result action, category settings and
# per-source refresh controls under the real Windows PowerShell release gate.
$subtitleSearchStart = $player.IndexOf('private fun showSubtitleSearchPanel')
if ($subtitleSearchStart -lt 0) {
    $problems.Add('Compact subtitle result panel is missing.')
} else {
    $subtitleSearch = $player.Substring($subtitleSearchStart)
    if ($subtitleSearch -notmatch 'val resultDetails = LinearLayout' -or
        $subtitleSearch -notmatch 'downloadButton\.contentDescription\s*=\s*"Download subtitle:' -or
        $subtitleSearch -notmatch 'row\.addView\(downloadButton,\s*LinearLayout\.LayoutParams\(dp\(44\),\s*dp\(44\)\)\)' -or
        $subtitleSearch -match 'row\.addView\(downloadButton,\s*LinearLayout\.LayoutParams\(-1') {
        $problems.Add('OpenSubtitles results must use a compact, accessible trailing download icon rather than a full-width button.')
    }
}
if ($settingsMobile -notmatch 'createCategoryPage\("Connections"' -or
    $settingsMobile -notmatch 'createCategoryPage\("Downloads & storage"' -or
    $settingsMobile -notmatch 'createCategoryPage\("Library & artwork"' -or
    $settingsMobile -notmatch 'createCategoryPage\("Subtitles"' -or
    $settingsMobile -notmatch 'createCategoryPage\("Playback"' -or
    $settingsMobile -notmatch 'createCategoryPage\("Security & privacy"') {
    $problems.Add('Phone Settings must expose all six categorized settings sections.')
}
if ($sourceManagerMobile -notmatch 'Refresh now' -or
    $sourceManagerMobile -notmatch 'Auto refresh' -or
    $sourceManagerMobile -notmatch 'fun chooseRefreshInterval\(source: Source\)' -or
    $sourceManagerMobile -notmatch 'fun refreshSourceNow\(source: Source\)' -or
    $sourceManagerMobile -notmatch 'Your previous library was retained') {
    $problems.Add('Phone Source Manager must expose manual refresh, automatic intervals and failure-safe feedback.')
}
# Validate the real per-source refresh contract without depending on one Kotlin
# collection literal. The worker currently uses listOf(0, 6, 12, 24), not intArrayOf.
$refreshIntervalsValid = [regex]::IsMatch($refreshWorker, 'require\s*\(\s*hours\s+in\s+(?:listOf|setOf|intArrayOf)\s*\(\s*0\s*,\s*6\s*,\s*12\s*,\s*24\s*\)\s*\)')
$refreshUniqueName = [regex]::IsMatch($refreshWorker, 'private\s+fun\s+unique\s*\(\s*sourceId\s*:\s*Long\s*\)\s*=\s*"playlist_refresh_\$sourceId"')
$refreshUniqueEnqueue = [regex]::IsMatch($refreshWorker, 'enqueueUniquePeriodicWork\s*\(\s*unique\s*\(\s*sourceId\s*\)\s*,\s*ExistingPeriodicWorkPolicy\.UPDATE')
$refreshNetworkConstraint = $refreshWorker -match 'NetworkType\.CONNECTED'
$refreshBatteryConstraint = $refreshWorker -match 'setRequiresBatteryNotLow\s*\(\s*true\s*\)'
$refreshTimestampWrite = [regex]::IsMatch($refreshWorker, 'putLong\s*\(\s*"last_success_\$sourceId"\s*,\s*System\.currentTimeMillis\s*\(\s*\)\s*\)')
$refreshScanIndex = $refreshWorker.IndexOf('catalog.scan(source)')
$refreshSuccessIndex = $refreshWorker.IndexOf('markSuccessfulRefresh(applicationContext, id)')
$refreshRecordedAfterSuccess = $refreshScanIndex -ge 0 -and $refreshSuccessIndex -gt $refreshScanIndex
if (-not $refreshIntervalsValid -or -not $refreshUniqueName -or -not $refreshUniqueEnqueue -or
    -not $refreshNetworkConstraint -or -not $refreshBatteryConstraint -or
    -not $refreshTimestampWrite -or -not $refreshRecordedAfterSuccess) {
    $problems.Add('Per-source refresh must allow 0/6/12/24-hour intervals, enqueue one unique job per source, require connected network and non-low battery, and record its last-success timestamp only after a successful catalogue scan.')
}
$basicAuthPolicy = ReadSource 'provider\ProviderBasicAuthPolicy.kt'
$basicAuthInterceptor = ReadSource 'provider\ProviderMediaRedirectInterceptor.kt'
if ($basicAuthPolicy -notmatch 'authorizationHeader' -or $basicAuthInterceptor -notmatch 'ProviderBasicAuthPolicy\.authorizationHeader' -or $basicAuthInterceptor -notmatch 'username\(""\)\.password\(""\)' -or $basicAuthInterceptor -notmatch 'headersForRedirect') { $problems.Add('M3U Basic-auth URL user-info must become an initial-origin Authorization header, be removed from URLs, and remain subject to cross-origin credential stripping.') }
$urlNormalizer = ReadSource 'provider\ProviderUrlNormalizer.kt'
$network = ReadSource 'provider\Network.kt'
$resumePolicy = ReadSource 'provider\ProgressiveResumePolicy.kt'
$subtitleAppearance = ReadSource 'ui\SubtitleAppearance.kt'
if ($subtitleAppearance -notmatch 'import androidx\.annotation\.OptIn' -or $subtitleAppearance -notmatch 'import androidx\.media3\.common\.util\.UnstableApi' -or $subtitleAppearance -notmatch '(?s)@OptIn\(UnstableApi::class\)\s+fun applyTo\(' -or $subtitleAppearance -match 'import kotlin\.OptIn') { $problems.Add('SubtitleAppearance.applyTo must use the explicit AndroidX OptIn annotation for Media3 UnstableApi; do not use Kotlin OptIn or suppress the Lint finding.') }
$subtitleOverlay = ReadSource 'ui\DownloadedSubtitleOverlay.kt'
# Android Lint ByteOrderMark gate: reject U+FEFF embedded in Kotlin/Java source.
# A visible BOM character inside a Kotlin char literal is still an actual source BOM;
# write the escaped sequence \\uFEFF instead.
foreach ($sourceFile in (Get-ChildItem -LiteralPath (Join-Path $root 'app\src\main\java') -Recurse -File | Where-Object { $_.Extension -in @('.kt', '.java') })) {
    $sourceText = [System.IO.File]::ReadAllText($sourceFile.FullName, [System.Text.Encoding]::UTF8)
    if ($sourceText.IndexOf([char]0xFEFF) -ge 0) { $problems.Add("Embedded U+FEFF source character triggers Android Lint ByteOrderMark: $($sourceFile.FullName)") }
}
$phoneSourceForm = ReadSource 'ui\MobileSourceActivity.kt'
$tvSourceForm = ReadSource 'ui\SourceActivity.kt'
if ($network -notmatch 'ProviderUrlNormalizer\.normalize\(url\)' -or $urlNormalizer -notmatch '\(\?i\)\^https\?://' -or $urlNormalizer -notmatch 'matchedHttpScheme\.lowercase') { $problems.Add('Shared provider URL normalizer must accept mixed-case HTTP(S) schemes without double-prefixing.') }
if ($phoneSourceForm -notmatch 'TYPE_TEXT_VARIATION_URI' -or $tvSourceForm -notmatch 'TYPE_TEXT_VARIATION_URI') { $problems.Add('Phone and TV source URL fields must use URI keyboard mode to prevent automatic sentence capitalization.') }
if ($phoneSourceForm -notmatch 'Network\.validHttp\(Network\.normalize\(parsedEndpoint\)\)' -or $tvSourceForm -notmatch 'Network\.validHttp\(Network\.normalize\(endpointUrl\)\)') { $problems.Add('M3U, Xtream and Stalker setup must share the same normalized URL validation path.') }
if ($player -notmatch 'FLAG_KEEP_SCREEN_ON' -or $player -notmatch 'Keep the ticker alive even while the initial stream is resolving') { $problems.Add('Phone playback must keep the display awake while playing/buffering and keep its timeline ticker alive.') }
if ($service -notmatch 'class PlaybackKeepAliveService : MediaLibraryService\(\)' -or
    $service -notmatch 'MediaLibrarySession\.Builder\(this, wrapped, libraryCallback\)' -or
    $service -notmatch 'Notification\.MediaStyle\(\)' -or
    $service -notmatch 'setMediaSession\(session\.platformToken\)' -or
    $service -notmatch 'ACTION_PLAY' -or $service -notmatch 'ACTION_PAUSE' -or $service -notmatch 'ACTION_STOP') {
    $problems.Add('Background playback must expose the Media3 media-library/session, Play/Pause/Stop transport controls and a session-backed media-style notification.')
}
if ($recovery -notmatch 'resolveUrl\(state\.context,\s*state\.source,\s*state\.item,\s*forcePortalHandshake\s*=\s*rejected\)' -or $recovery -notmatch 'clientRefreshAttempted' -or $recovery -notmatch 'player\.setMediaItem\(refreshedItem, position\)' -or $factory -notmatch 'IptvLoadErrorPolicy') { $problems.Add('Playback must retry transient failures, refresh a rejected Stalker/provider URL, and resume VOD at the saved position.') }
if ($factory -notmatch '60_000' -or $factory -notmatch '90_000' -or $streamCache -notmatch '384L \* 1024L \* 1024L' -or $streamCache -notmatch 'fun cacheKeyFactory') { $problems.Add('VOD buffering and bounded, credential-safe stream cache are missing.') }
if ($navigation -notmatch 'NOW PLAYING' -or $navigation -notmatch 'snapshot\.item\.artwork' -or $navigation -notmatch 'PlayerBackgroundRuntime\.player') { $problems.Add('Shared navigation must show artwork and Play/Pause for the retained player session.') }
if ($diagnostics -notmatch 'httpStatus=' -or $diagnostics -notmatch 'fun read\(context: Context\)' -or $diagnostics -notmatch 'URL_PATTERN' -or $diagnostics -notmatch 'CREDENTIAL_PATTERN' -or $diagnostics -notmatch 'sanitizeNote\(note\)' -or $diagnostics -notmatch 'sanitizeNote\(diagnostic\)' -or $diagnostics -notmatch 'sanitizeReport' -or $settingsMobile -notmatch 'MobileUi\.button\(this, \"Copy diagnostics\"' -or $settingsMobile -notmatch 'PlaybackDiagnostics\.read\(this\)' -or $settingsMobile -notmatch 'ClipboardManager') { $problems.Add('Playback error diagnostics must redact URLs/credentials, record HTTP status and be copyable from Settings.') }
if ($sourceManagerMobile -notmatch 'Playback connection options' -or $sourceManagerMobile -notmatch 'user_agent_\$\{source\.id\}') { $problems.Add('Phone Source Manager must expose per-source playback User-Agent settings for provider compatibility.') }
foreach ($screen in @('MobileVodDetailsActivity.kt','MobileSourceActivity.kt','MobileBackupActivity.kt','MobileUsageActivity.kt','MobileSecurityActivity.kt')) { $screenText = ReadSource ('ui\' + $screen); if ($screenText -notmatch 'MobileNavigation\.create') { $problems.Add("Shared mini-player navigation missing from $screen.") } }
if ($factory -notmatch 'val appContext = context\.applicationContext' -or $factory -notmatch 'ExoPlayer\.Builder\(appContext') { $problems.Add('Background player must not retain an Activity context after the screen closes.') }
$all = ReadSource 'ui\MobileAllLibraryActivity.kt'
$single = ReadSource 'ui\MobileLibraryActivity.kt'
if ($all.IndexOf('val rawPage = withContext') -gt $all.IndexOf('repository.searchStalkerVod(src, kind, searchTerm')) { $problems.Add('Unified Movies/Series local results must be loaded before provider search.') }
if ($single.IndexOf('var rows = withContext') -lt 0 -or $single.IndexOf('var rows = withContext') -gt $single.IndexOf('val runProviderSearch') -or $single.IndexOf('val runProviderSearch') -gt $single.IndexOf('repository.searchStalkerVod(source, kind, query')) { $problems.Add('Per-source Movies/Series search must query local indexes before remote provider search.') }
$db = ReadSource 'data\TvDatabase.kt'
if ($db -notmatch 'runCatching\s*\{\s*readRows\(true\)\s*\}') { $problems.Add('FTS query must fall back to LIKE when FTS query evaluation fails.') }
$live = ReadSource 'ui\MobileLiveActivity.kt'
if ($live -match 'alreadyCategorized\s*=') { $problems.Add('Stalker category recovery still skips existing but stale category data.') }
if ($live -notmatch 'stalker_live_categories_repaired_v2_') { $problems.Add('One-time Stalker Live category recovery key is missing.') }
$stalker = ReadSource 'provider\StalkerProvider.kt'
if ($stalker -notmatch 'get_categories') { $problems.Add('Stalker alternate category-directory action is missing.') }
if ($stalker -notmatch 'if\(allRows\.isNotEmpty\(\) && allHasGroups\)') { $problems.Add('Stalker all-channel response must not short-circuit ungrouped-category recovery.') }
$vodDetails = ReadSource 'ui\MobileVodDetailsActivity.kt'
$series = ReadSource 'ui\MobileSeriesActivity.kt'
if ($series -notmatch 'list\.scrollToPosition\(0\)' -or $series -notmatch 'Jump to first episode' -or $series -notmatch 'Jump to last episode') { $problems.Add('Episode sorting must return to the top and provide quick first/last navigation.') }
if ($vodDetails -notmatch 'withContext\(Dispatchers\.IO\) \{\s*OfflineContentStore\.find' -or $vodDetails -notmatch 'withContext\(Dispatchers\.IO\) \{ OfflineDownloadManager\.enqueue') { $problems.Add('Movie download button must perform storage lookup and WorkManager enqueue off the UI thread.') }
if ($series -notmatch 'withContext\(Dispatchers\.IO\) \{\s*OfflineContentStore\.find' -or $series -notmatch 'withContext\(Dispatchers\.IO\) \{\s*OfflineDownloadManager\.enqueue') { $problems.Add('Series episode download button must perform storage lookup and enqueue off the UI thread.') }
if ($vodDetails -notmatch 'movieDownloadBusy' -or $vodDetails -notmatch 'catch \(cancel: kotlinx\.coroutines\.CancellationException\)') { $problems.Add('Movie download button must guard duplicate taps and propagate coroutine cancellation.') }
if ($series -notmatch 'catch \(cancel: kotlinx\.coroutines\.CancellationException\)') { $problems.Add('Series download must not swallow lifecycle cancellation.') }
$worker = ReadSource 'data\OfflineDownloadWorker.kt'
$manager = ReadSource 'data\OfflineDownloadManager.kt'
$queue = ReadSource 'ui\DownloadsActivity.kt'
if ($worker -notmatch 'FOREGROUND_SERVICE_TYPE_DATA_SYNC') { $problems.Add('Download worker must use Android 10+ dataSync foreground service type.') }
# CoroutineWorker owns a final onStopped(); cancellation cleanup must execute inside doWork.
# Lock release is conditional because Mutex.lock() itself is cancellable.
if ($worker -match 'override\s+fun\s+onStopped\s*\(') {
    $problems.Add('OfflineDownloadWorker must not override CoroutineWorker.onStopped(); persist stop state from doWork cancellation.')
}
if ($worker -notmatch '(?s)DOWNLOAD_MUTEX\.lock\(\)\s*downloadLockAcquired\s*=\s*true\s*return runDownload\(\)' -or
    $worker -notmatch '(?s)catch \(cancel: CancellationException\)\s*\{.*?persistStoppedProgress\(\).*?throw cancel.*?finally\s*\{\s*if \(downloadLockAcquired\) DOWNLOAD_MUTEX\.unlock\(\)') {
    $problems.Add('OfflineDownloadWorker must persist resumable progress on coroutine cancellation and release DOWNLOAD_MUTEX only after successful acquisition.')
}
if ($worker -notmatch '(?s)var cachedBefore\s*=.*?var retainedBytes\s*=.*?if \(retainedBytes <= 0L && cachedBefore <= 0L') {
    $problems.Add('Mutable download resume baselines must be declared before the stale-resume-notice condition uses them.')
}
if ($worker -notmatch 'if \(retry\) Result\.retry\(\)\s*\n\s*else Result\.failure') { $problems.Add('Download worker catch branch must return retry or failure as the try expression result.') }
if ($worker -notmatch 'import androidx\.annotation\.OptIn' -or $worker -notmatch 'import androidx\.media3\.common\.util\.UnstableApi' -or $worker -notmatch '(?s)@OptIn\(UnstableApi::class\)\s+private fun resetCacheAfterChangedSource') { $problems.Add('OfflineDownloadWorker.resetCacheAfterChangedSource must use androidx.annotation.OptIn for Media3 UnstableApi.') }
if ($worker -notmatch 'runCatching\s*\{\s*notifyFinished') { $problems.Add('Download notifications must not crash worker completion handling.') }
$homeSource = ReadSource 'ui\MobileHomeActivity.kt'
if ($homeSource -notmatch 'val resultsStart = \(body\.indexOfChild\(homeSearch\) \+ 1\)\.coerceAtLeast\(0\)') { $problems.Add('Home search must identify the persistent search input dynamically before replacing results.') }
if ($homeSource -notmatch 'while \(body\.childCount > resultsStart\) body\.removeViewAt\(resultsStart\)') { $problems.Add('Home search must clear only result views, not the search field or header.') }
if ($homeSource -match 'MobileSourceManagerActivity::class\.java' -or $homeSource -notmatch 'settingsButton\.setOnClickListener \{ startActivity\(Intent\(this, MobileSettingsActivity::class\.java\)\) \}') { $problems.Add('Home must navigate to Settings; source management belongs inside Settings only.') }
if ($homeSource -notmatch 'Add your first source') { $problems.Add('First-run Home must offer Add your first source.') }
if ($homeSource -notmatch 'railTitle = "Continue watching"' -or $homeSource -notmatch 'HorizontalScrollView\(this\)' -or $homeSource -notmatch 'posterFrame\.addView\(poster') { $problems.Add('Continue Watching must render as an artwork rail, not a vertical text list.') }
if ($homeSource -notmatch 'addContentRail\("Recently played"' -or $homeSource -notmatch 'addContentRail\("Recently added movies"' -or $homeSource -notmatch 'addContentRail\("Recently added series"') { $problems.Add('Recently Played and the Home catalogue sections must use horizontal poster rails.') }
if ($homeSource -match 'MobileSourceManagerActivity::class\.java' -or $homeSource -notmatch 'settingsButton\.setOnClickListener \{ startActivity\(Intent\(this, MobileSettingsActivity::class\.java\)\) \}') { $problems.Add('Populated Home must not expose Manage/Add Source; its settings control must open Settings directly.') }
$settingsSource = ReadSource 'ui\MobileSettingsActivity.kt'
if ($settingsSource -notmatch 'Manage IPTV sources' -or $settingsSource -notmatch 'MobileSourceManagerActivity::class\.java') { $problems.Add('Manage Sources must remain available inside Settings.') }
$progressStore = ReadSource 'data\OfflineDownloadProgressStore.kt'
if ($progressStore -notmatch '(?s)suppliedTotal\.takeIf\s*\{\s*it\s*>\s*0L\s*\}\s*\?:\s*preferences\.getLong' -or $worker -notmatch '(?s)val safeTotal\s*=\s*total\.takeIf\s*\{\s*it\s*>\s*0L\s*\}\s*\?:\s*previousTotal') { $problems.Add('Download progress must retain the known total if the CDN response omits Content-Length.') }
if ($queue -notmatch 'postDelayed\(this, 850L\)' -or $queue -notmatch 'refreshProgressViews\(\)' -or $queue -notmatch 'of \$\{formatBytes\(values\.total\)\} downloaded') { $problems.Add('Downloads screen must keep refreshing a visible bar with bytes, total and percentage.') }
$offlineStore = ReadSource 'data\OfflineContentStore.kt'
if ($offlineStore -notmatch 'actualBytes >= expectedBytes' -or $offlineStore -notmatch 'OFFLINE_FILE_SIZE_MISMATCH' -or $offlineStore -notmatch 'OFFLINE_CACHE_SIZE_MISMATCH') { $problems.Add('Offline library must reject incomplete file/cache records instead of showing them as ready.') }
if ($player -notmatch 'offlineOnlyRequested && offlineRecord == null' -or $player -notmatch 'activeMimeType = offlineRecord\?\.mimeType' -or $player -notmatch 'mimeTypeHint = activeMimeType') { $problems.Add('Offline playback must fail closed when media is missing and preserve the stored MIME type.') }
$subtitleParser = ReadSource 'data\DownloadedSubtitleParser.kt'
$subtitleAndroidTest = ReadProject 'app\src\test\java\com\techgorb\iptv\nativeapp\data\DownloadedSubtitleParserTest.kt'
if ($subtitleParser -notmatch 'positionMs\s*>=\s*cue\.endMs\s*->\s*low\s*=\s*middle\s*\+\s*1') { $problems.Add('Subtitle cue lookup must use end-exclusive timing (positionMs >= cue.endMs advances past the cue).') }
if ($subtitleAndroidTest -notmatch 'cueLookupHonoursGapsAndEndExclusiveTiming' -or $subtitleAndroidTest -notmatch 'cueAt\(cues, 2_000L\)' -or $subtitleAndroidTest -notmatch 'cueAt\(cues, 2_500L\)' -or $subtitleAndroidTest -notmatch 'cueAt\(cues, 3_000L\)') { $problems.Add('Android subtitle unit tests must cover cue end, inter-cue gap and next cue start boundaries.') }
$subtitleImporter = ReadSource 'data\SubtitleFileImporter.kt'
$formatPolicy = ReadSource 'provider\PlaybackFormatPolicy.kt'
$networkPolicy = ReadSource 'provider\PlaybackNetworkPolicy.kt'
$subtitleOverlay = ReadSource 'ui\DownloadedSubtitleOverlay.kt'
if ($player -notmatch 'enableDownloadedSubtitle\(downloaded\.first\)' -or $player -notmatch 'savedSubtitle\?\.let \{ enableDownloadedSubtitle\(it\.file\) \}') { $problems.Add('Downloaded subtitles must automatically enable after download and when reopening the same title.') }
if ($player -match 'setSubtitleConfigurations\(listOf\(config\)\)' -or $player -notmatch 'DownloadedSubtitleOverlay\(this, videoHost\)' -or $subtitleOverlay -notmatch 'currentPlayer\.currentPosition') { $problems.Add('Downloaded subtitles must use the playback-clock overlay, not rebuild or re-prepare the video.') }
if ($player -notmatch 'PlayerPanelChoice\("(Off|Subtitles off)"' -or $player -notmatch 'trailingAction = \{ removeDownloadedSubtitle\(\) \}' -or $player -notmatch 'Delete downloaded subtitle' -or $vlcActivity -notmatch 'PlayerActionSheet\.Item\("Subtitles off"' -or $vlcActivity -notmatch 'trailingAction = \{ removeSavedSubtitle\(\) \}' -or $vlcActivity -notmatch 'Delete downloaded subtitle' -or $playerActionSheet -notmatch 'setTextColor\(MobileUi\.DANGER\)' -or $playerActionSheet -notmatch 'if \(item\.trailingAction != null\)') { $problems.Add('Both player paths must offer subtitle Off and a red adjacent delete action for downloaded subtitles.') }
if ($subtitleParser -notmatch 'parseAss' -or $subtitleParser -notmatch 'StandardCharsets\.UTF_16LE' -or $subtitleParser -notmatch 'StandardCharsets\.UTF_16BE') { $problems.Add('Downloaded subtitle parser must support SRT/WebVTT, ASS/SSA and common UTF-16 files.') }
if ($subtitleImporter -notmatch 'importUri' -or $subtitleImporter -notmatch 'importBytes' -or $subtitleImporter -notmatch 'ZipInputStream') { $problems.Add('Phone-picked and OpenSubtitles subtitles must share a bounded file/ZIP importer.') }
if ($subtitleParser -match 'XMLConstants\.ACCESS_EXTERNAL_DTD|XMLConstants\.ACCESS_EXTERNAL_SCHEMA' -or $subtitleParser -notmatch 'http://javax\.xml\.XMLConstants/property/accessExternalDTD' -or $subtitleParser -notmatch 'http://javax\.xml\.XMLConstants/property/accessExternalSchema') { $problems.Add('TTML parser must use Android-compatible JAXP property URI strings, not unavailable XMLConstants fields.') }
if ($subtitleClient -notmatch 'fun download\(context: Context, fileId: Long, contentKey: String\): File' -or $subtitleClient -notmatch 'SubtitleFileImporter\.importBytes\(context, bytes, contentKey, "OpenSubtitles"\)\.file') { $problems.Add('OpenSubtitles download must return the File expected by the existing mobile-player caller after using the shared importer.') }
if ($player -notmatch 'ActivityResultContracts\.OpenDocument' -or $player -notmatch 'subtitleFilePicker\.launch\(arrayOf\("\*/\*"\)') { $problems.Add('Mobile player must expose the Android document picker for subtitle files.') }
if ($player -notmatch 'lifecycle\.whenResumed' -or $player -notmatch 'SubtitleFileImporter\.importUri' -or $player -notmatch 'enableDownloadedSubtitle\(imported\.file\)') { $problems.Add('Phone subtitle import must wait for RESUMED and activate the selected local subtitle.') }
if ($formatPolicy -notmatch '"mkv"' -or $formatPolicy -notmatch '"m3u8"' -or $formatPolicy -notmatch '"mpd"' -or $formatPolicy -notmatch '"flv"') { $problems.Add('Playback MIME policy must recognize common progressive and adaptive container formats.') }
if ($networkPolicy -match '"rtsp"\s*->\s*true') { $problems.Add('RTSP must be handled by Media3 RTSP routing, not the generic HTTP/segmented-download scheme allow-list.') }
$downloadLog = ReadSource 'data\DownloadDebugLog.kt'
if ($downloadLog -notmatch 'fun recordFailure' -or $downloadLog -notmatch 'DOWNLOAD_FAILURE' -or $downloadLog -notmatch 'URL REDACTED' -or $downloadLog -notmatch 'MAX_BYTES') { $problems.Add('Download diagnostic logger must record bounded failure details and redact complete URLs.') }
if ($worker -notmatch 'DownloadDebugLog\.record' -or $worker -notmatch 'DownloadDebugLog\.recordFailure' -or $worker -notmatch 'HTTP_TRANSFER_STARTED' -or $worker -notmatch 'STORAGE_READY') { $problems.Add('Download worker must log queue lifecycle stages, storage validation and transfer errors.') }
if ($manager -notmatch 'DOWNLOAD_QUEUED' -or $manager -notmatch 'queue_request') { $problems.Add('Download queue requests and queue failures must appear in the diagnostic log.') }
if ($manifest -notmatch 'android:name="\.ui\.DownloadsActivity"') { $problems.Add('Downloads activity is missing from the manifest.') }
if ($queue -notmatch 'getWorkInfosByTagLiveData' -or $queue -notmatch 'KEY_PROGRESS_BYTES' -or $queue -notmatch 'KEY_TOTAL_BYTES') { $problems.Add('Downloads screen must display live WorkManager byte progress.') }
if ($queue -match 'ScrollView\.LayoutParams') { $problems.Add('ScrollView.LayoutParams is not an Android class; use ViewGroup.LayoutParams or a valid child layout params type.') }
if ($queue -notmatch 'addView\(logView, android\.view\.ViewGroup\.LayoutParams\(-1, -2\)\)') { $problems.Add('Download debug log TextView must use ViewGroup.LayoutParams when added to ScrollView.') }
if ($queue -notmatch 'OfflineDownloadManager\.pause' -or $queue -notmatch 'OfflineDownloadManager\.resume' -or $queue -notmatch 'OfflineDownloadManager\.cancel') { $problems.Add('Downloads screen must expose pause, resume and cancel actions.') }
if ($queue -notmatch 'showDownloadDebugLog' -or $queue -notmatch 'copyDownloadDebugLog' -or $queue -notmatch 'ClipboardManager' -or $queue -notmatch 'DownloadDebugLog\.read') { $problems.Add('Downloads screen must display the local diagnostic log and provide a Copy button.') }
if ($manager -match 'work\.inputData' -or $queue -match 'work\.inputData') { $problems.Add('WorkInfo does not expose inputData; queue metadata must be read from persisted metadata tags.') }
if ($manager -notmatch 'metadataFor\(context: Context, work: WorkInfo\)' -or $manager -notmatch '\.addTag\(metadataTag\)' -or $manager -notmatch 'getSharedPreferences\(META_PREFS') { $problems.Add('Download WorkInfo rows must recover their persisted metadata by a deterministic WorkManager tag.') }
if ($manager -match 'identity\(work\)') { $problems.Add('Pause/resume/cancel must not attempt to read non-existent WorkInfo inputData.') }
if ($manager -notmatch 'fun pause\(context: Context, work: WorkInfo\)' -or $manager -notmatch 'fun resume\(context: Context, work: WorkInfo\)') { $problems.Add('Download manager must preserve pause/resume workflow.') }
if ($worker -notmatch 'notifyProgress\(title, downloaded, ' -or $worker -notmatch 'setProgress') { $problems.Add('Download worker must publish progress and update its notification.') }
if ($unifiedPlayerChrome -notmatch '(?s)val actions = LinearLayout.*?aspectButton = button\(.*?listOf\(audioButton, subtitlesButton, speedButton, aspectButton, moreButton, fullscreenButton\)\.forEach.*?actions\.addView\(action.*?bottomShade\.addView\(actions.*?bottomControls\.addView\(bottomShade.*?overlay\.addView\(bottomControls' -or $unifiedPlayerChrome -match 'host\.addView\(aspectButton') { $problems.Add('Picture-size button must be in the shared bottom control row, not floating over the timestamp.') }
if ($manager -notmatch '\.result\.get\(15, TimeUnit\.SECONDS\)') { $problems.Add('WorkManager enqueue persistence must be awaited off the UI thread.') }
if ($all -notmatch 'catalogue_sort_all_\$\{kind\.name\}_\$\{selectedSourceId \?: 0L\}_') { $problems.Add('Unified sorting must have per-source/per-category preference scope.') }
if ($single -notmatch 'catalogue_sort_source_\$\{source\.id\}_\$\{kind\.name\}_') { $problems.Add('Per-source sorting must have per-category preference scope.') }


# 0.10.68 consolidated metadata, source setup, downloads, subtitle and mini-player gates.
$tmdbPolicy = ReadSource 'data\TmdbMatchPolicy.kt'
$tmdbClient = ReadSource 'data\TmdbClient.kt'
$xtreamProvider = ReadSource 'provider\XtreamProvider.kt'
$xtreamPathEncoder = ReadSource 'provider\XtreamPathSegmentEncoder.kt'
$m3uProvider = ReadSource 'provider\M3uProvider.kt'
$subtitleMemory = ReadSource 'data\SubtitleMemory.kt'
$offlineManager = ReadSource 'data\OfflineDownloadManager.kt'
$offlineNetwork = ReadSource 'provider\Network.kt'
$offlineStore = ReadSource 'data\OfflineContentStore.kt'
if ($xtreamProvider -notmatch 'ProviderUrlNormalizer\.normalizeXtreamServer\(source\.server\)' -or
    $xtreamProvider -notmatch 'Network\.encodePathSegment\(source\.username\)' -or
    $xtreamProvider -notmatch 'Network\.encodePathSegment\(source\.password\)' -or
    $xtreamProvider -notmatch 'Network\.encodePathSegment\(streamId\)' -or
    $xtreamPathEncoder -notmatch 'value\.toByteArray\(Charsets\.UTF_8\)' -or
    $xtreamPathEncoder -notmatch '0x7e') {
    $problems.Add('Xtream playback URLs must normalize copied API endpoints and encode username, password and stream IDs as RFC 3986 path segments.')
}
# The current recovery path intentionally uses a verified-provider capability rather
# than a SourceType.XTREAM-only check: a get.php M3U source may be promoted to its
# authenticated Xtream companion after a successful API catalogue commit.
$playback404CapabilityGate = $recovery -match 'status in setOf\(401, 403, 404\)' -and
    $recovery -match 'usesXtreamMediaRoute' -and
    $recovery -match 'state\.item\.url\.isBlank\(\)'
$playback404SingleRefresh = $recovery -match 'state\.xtreamExtensionRefreshAttempted' -and
    $recovery -match 'refreshMediaLocation\(state\.item, forceServerRefresh = true\)' -and
    $recovery -match 'playbackUrl\(state\.item, location\)' -and
    $recovery -match 'freshUrl == state\.url'
$extensionChangeIsRequired = $xtreamProvider -match 'XtreamMediaLocationPolicy\.resolve' -and
    $xtreamProvider -match 'movie\?\.opt\(\"stream_id\"\)' -and
    $xtreamProvider -match 'movie\?\.optString\(\"container_extension\"\)' -and
    $xtreamProvider -match 'Network\.encodePathSegment\(streamId\)' -and
    $xtreamProvider -match '\$idSegment\.\$ext'
$download404SingleRefresh = $worker -match 'usesXtreamApi' -and
    $worker -match 'xtreamProvider\.refreshMediaLocation\(item, forceServerRefresh = true\)' -and
    $worker -match 'xtreamProvider\.playbackUrl\(item, location\)' -and
    $worker -match 'val originalProbeUrl = parsed\.url' -and
    $worker -match 'ProviderRefreshRetryPolicy' -and
    $worker -match 'shouldRetryXtream\(originalProbeUrl, parsed\.url\)' -and
    $worker -match 'if \(!retryAllowed\)' -and
    $worker -match 'XTREAM_DOWNLOAD_LOCATION_REFRESHED' -and
    $worker -match 'Network\.inspectDownloadStream\(\s*parsed\.url'
$http404DoesNotWorkManagerRetry = $worker -match 'message\.contains\("HTTP 404", true\)' -and
    $worker -match 'val retry = shouldRetry\(error\)'
$downloadDiagnosticsRedacted = $downloadLog -match 'redact\(event\)' -and
    $downloadLog -match 'redact\(details\)' -and
    $downloadLog -match 'https\?://' -and
    $downloadLog -match 'username\|password\|token'
$playbackDiagnosticsRedacted = $diagnostics -match 'Never records URLs, headers or provider credentials' -and
    $diagnostics -notmatch 'state\.url|source\.username|source\.password|source\.server'
if (-not $playback404CapabilityGate -or -not $playback404SingleRefresh -or
    -not $extensionChangeIsRequired -or -not $download404SingleRefresh -or
    -not $http404DoesNotWorkManagerRetry -or -not $downloadDiagnosticsRedacted -or
    -not $playbackDiagnosticsRedacted -or $xtreamProvider -notmatch 'get_vod_info' -or
    $xtreamProvider -notmatch 'get_series_info' -or $worker -notmatch 'XTREAM_DOWNLOAD_TARGET') {
    $problems.Add('Xtream 404 recovery must use the verified Xtream capability, fetch authoritative VOD/episode stream IDs and extensions once, retry only after the provider location changes the URL, never WorkManager-retry a deterministic 404, and keep playback/download diagnostics redacted.')
}
$providerRefreshTest = Join-Path $root 'tests\check-0.10.84-provider-refresh-recovery.py'
if (-not (Test-Path -LiteralPath $providerRefreshTest)) { $problems.Add('Provider refresh recovery regression test is missing.') }
$providerRefreshRunner = Join-Path $root 'tests\run-provider-refresh-retry-policy-tests.sh'
if (-not (Test-Path -LiteralPath $providerRefreshRunner)) { $problems.Add('Provider refresh retry policy JVM regression runner is missing.') }
$requestProfileTest = Join-Path $root 'tests\check-0.10.72-pcap-wire-compatibility.py'
if (-not (Test-Path -LiteralPath $requestProfileTest)) { $problems.Add('Reference-capture-informed request-profile regression test is missing.') }
$requestProfiles = ReadSource 'provider\IptvRequestProfiles.kt'
# Captures are protocol references only. Runtime traffic must identify AUREA,
# retain identity encoding for stable range semantics, and never spoof TiviMate.
$aureaClientIdentity = $requestProfiles -match 'AUREA IPTV Player' -and
    $requestProfiles -match 'fun aureaUserAgent' -and
    $requestProfiles -notmatch 'TiviMate/5\.3\.3'
$mediaIdentityEncoding = $requestProfiles -match '"Accept-Encoding" to "identity"' -and
    $requestProfiles -notmatch '"Icy-MetaData" to "1"' -and
    $factory -match 'IptvRequestProfiles\.mediaHeaders'
$providerProfiles = $m3uProvider -match 'IptvRequestProfiles\.m3uHeaders' -and
    $xtreamProvider -match 'IptvRequestProfiles\.apiHeaders'
$safeRedirectPropagation = $network -match 'safeHeadersForRedirect' -and
    $network -match '"user-agent"' -and $network -match '"accept-encoding"' -and
    $network -match '"icy-metadata"' -and
    $network -match 'safeHeadersForRedirect\(activeHeaders, response\.request\.url, targetUrl\)'
if (-not $aureaClientIdentity -or -not $mediaIdentityEncoding -or
    -not $providerProfiles -or -not $safeRedirectPropagation) {
    $problems.Add('Reference-capture transport regression: AUREA identity, API compression negotiation, media identity encoding, M3U/Xtream API profiles and safe redirect propagation must be retained without app impersonation.')
}
if ($tmdbPolicy -notmatch 'titleQueries' -or $tmdbPolicy -notmatch 'overview' -or $tmdbPolicy -notmatch 'hints\.cast' -or $tmdbPolicy -notmatch 'hints\.director' -or $tmdbPolicy -notmatch 'hints\.genres' -or $tmdbPolicy -notmatch 'runtimeMinutes') { $problems.Add('TMDB matching must compare title variants, year, synopsis, cast, director, genre and runtime.') }
if ($tmdbClient -notmatch 'confidence' -or $tmdbClient -notmatch 'hasEnoughTitleEvidence' -or $tmdbClient -notmatch 'hasSeparation' -or $tmdbClient -notmatch 'cachedArtwork') { $problems.Add('TMDB matches must pass confidence/separation checks and expose cached artwork without API calls during scrolling.') }
if ($xtreamProvider -notmatch 'metadataValue\(\)' -or $xtreamProvider -notmatch 'metadata\.toString\(\)' -or $m3uProvider -notmatch 'metadataAliases' -or $m3uProvider -notmatch 'stalkerMeta=providerMetadata\.toString\(\)') { $problems.Add('Xtream and M3U imports must retain safe provider metadata for multi-signal TMDB validation.') }
if ($db -notmatch 'followRedirects=true' -or $db -notmatch 'server\.startsWith\("http://", true\)') { $problems.Add('Existing saved sources must auto-follow redirects and infer HTTP compatibility from an explicitly entered HTTP endpoint.') }
if ($phoneSourceForm -match 'visibility\s*=\s*View\.VISIBLE' -and $phoneSourceForm -match 'allowInsecureHttp') { $problems.Add('HTTP/redirect approvals must not be exposed as manual source-setup checkboxes.') }
if ($manager -notmatch 'ExistingWorkPolicy\.KEEP' -or $manager -notmatch 'fun pause\(' -or $worker -notmatch 'resumablePartialDataPreserved=true') { $problems.Add('Downloads must remain WorkManager-owned, independent of Activity navigation, and preserve partial data on pause.') }
# 0.10.80+ range resume contract. A no-validator request deliberately starts
# before the saved end by a bounded overlap; If-Range is sent only when a stable
# validator exists. Do not reintroduce the old previousBytes-only/mandatory
# If-Range assertions: they reject the overlap-verification implementation.
$rangeRequestUsesPlan = $offlineNetwork -match 'requestHeaders\["Range"\]\s*=\s*"bytes=\$\{resumePlan\.rangeStart\}-"'
$validatorHeaderIsConditional = $offlineNetwork -match 'if\s*\(resumeValidator\s*!=\s*null\)\s*requestHeaders\["If-Range"\]\s*=\s*resumeValidator'
$rangeResponseIsValidated = $offlineNetwork -match 'response\.code == 206' -and
    $offlineNetwork -match 'isUsableRangeWindow' -and
    $offlineNetwork -match 'isExpectedRangeStart\(resumePlan, rangeStart\)'
$overlapIsVerifiedBeforeAppend = $offlineNetwork -match 'overlapMatches\(savedOverlap, remoteOverlap\)' -and
    $offlineNetwork -match 'readSavedRange\(staging, resumePlan\.rangeStart, overlapCount\)' -and
    $offlineNetwork -match 'verifiedOverlapBytes = overlapCount\.toLong\(\)'
$fullResponseKeepsOldPartialUntilVerified = $offlineNetwork -match 'resumeCandidate' -and
    $offlineNetwork -match 'reconcileFullResponse' -and
    $offlineNetwork -match 'prefixMatches' -and
    $offlineNetwork -match 'Files\.move\(candidate\.toPath\(\), staging\.toPath\(\), StandardCopyOption\.REPLACE_EXISTING\)' -and
    $offlineNetwork -match 'resumeCandidate\?\.delete\(\)'
$workerDistinguishesRangeOutcomes = $worker -match 'RANGE_RESUME_ACCEPTED_OVERLAP_VERIFIED' -and
    $worker -match 'RANGE_200_FULL_RESPONSE_PREFIX_VERIFY_PENDING' -and
    $worker -match 'RANGE_UNSUPPORTED_RESTART_FROM_ZERO' -and
    $worker -match 'RANGE_200_SOURCE_CHANGED_SAFE_RESTART' -and
    $worker -match 'serverReturnedFullResponseInsteadOf206=true' -and
    $worker -match 'sourceChanged=true prefixMatches=false'
$workerExplainsSafeFullResponse = $worker -match 'fullResponseRestartedFromByteZero=true' -and
    $worker -match 'savedPartialPreservedForPrefixVerification=true' -and
    $worker -match 'The provider returned a full HTTP 200 response instead of a partial HTTP 206' -and
    $worker -match 'The complete response is being downloaded from byte 0 while the saved partial is protected and checked'
if (-not $rangeRequestUsesPlan -or -not $validatorHeaderIsConditional -or
    -not $rangeResponseIsValidated -or -not $overlapIsVerifiedBeforeAppend -or
    -not $fullResponseKeepsOldPartialUntilVerified -or -not $workerDistinguishesRangeOutcomes -or
    -not $workerExplainsSafeFullResponse) {
    $problems.Add('Download resume must use the planned Range start, conditionally send If-Range, validate the 206 Content-Range window, verify overlap bytes before appending, preserve the original partial during full-response reconciliation, and distinguish ignored ranges from changed media.')
}
if ($queue -notmatch 'confirmDeleteOfflineRecord' -or $queue -notmatch 'OfflineContentStore\.remove' -or $queue -notmatch 'Delete offline download') { $problems.Add('Offline VOD/episode rows must expose a confirmed local delete action.') }
if ($navigation -notmatch 'Close floating player' -or $navigation -notmatch 'PlaybackKeepAliveService\.stop\(activity\)' -or $navigation -match 'dismissMiniPlayer\(\)') { $problems.Add('Mini-player X must stop playback and release the shared player, not just hide the floating controls.') }
if ($navigation -notmatch 'setOnClickListener \{ openCurrentPlayer\(\) \}' -or $navigation -notmatch 'contentDescription = \"Open full player\"') { $problems.Add('Mini-player artwork/title must open the full player when touched.') }
$subtitleDownload = [regex]::Match($player, '(?s)private fun enableDownloadedSubtitle\(.*?private fun searchOpenSubtitles\(\)')
if (-not $subtitleDownload.Success -or $subtitleDownload.Value -match 'active\.setMediaItem|active\.prepare\(|active\.trackSelectionParameters' -or $subtitleDownload.Value -notmatch 'DownloadedSubtitleOverlay' -or $subtitleDownload.Value -notmatch 'overlay\?\.show\(cues\)') { $problems.Add('Downloaded subtitle activation must overlay captions without replacing media, preparing ExoPlayer or changing track selection.') }
if ($subtitleParser -notmatch 'lineSequence\(\)' -or $subtitleParser -notmatch 'payloadLines < 5' -or $subtitleParser -notmatch 'cues\.size < 8_000') { $problems.Add('Subtitle parsing must be streaming/bounded to avoid large-file memory crashes during playback.') }
if ($subtitleParser -match 'Regex\(' -or $subtitleClient -match 'Regex\(') { $problems.Add('OpenSubtitles detection, parsing and error sanitization must remain free of Android Regex/PatternNative compilation.') }
$subtitleMemory = ReadSource 'data\SubtitleMemory.kt'
if ($subtitleParser -match 'Regex\(' -or $subtitleClient -match 'Regex\(' -or $subtitleMemory -match 'Regex\(') { $problems.Add('The complete downloaded-subtitle lifecycle, including sync offsets, must remain free of Android Regex/PatternNative compilation.') }
$m3uVariants = ReadSource 'provider\XtreamM3uExportVariants.kt'
if ($m3uProvider -notmatch 'getPhpExportVariants\(request\.url\)' -or $m3uProvider -notmatch 'XtreamM3uExportVariants\.candidates' -or $m3uVariants -notmatch 'm3u_plus' -or $m3uVariants -notmatch 'output' -or $m3uProvider -notmatch 'single MPEG-TS media stream' -or $offlineNetwork -notmatch 'single MPEG-TS media stream') { $problems.Add('M3U import must retry authenticated get.php TS export variants and safely identify a single TS response.') }
if ($player -notmatch 'providerDurationMillis\(\)' -or $player -notmatch 'controlsHandler\.postDelayed\(this, 500L\)' -or $player -notmatch 'active\?\.let\(::playbackDuration\)') { $problems.Add('Seek bar must track media position, use timeline/provider duration fallback and keep a 500 ms updater.') }

# 0.10.68 codec / HLS / active timeline regression gates from real user diagnostics.
if ($recovery -notmatch 'DECODER_ALTERNATE_FALLBACK_REQUESTED' -or $recovery -notmatch '"default" -> if \(unsupportedSetting\) "software_first" else "hardware_first"' -or $recovery -notmatch '"hardware_first" -> "software_first"' -or $recovery -notmatch 'decoder_mode_pending_' -or $recovery -notmatch 'DECODER_RECOVERY_EXHAUSTED') { $problems.Add('Codec recovery must follow the selected decoder policy, use a software-first fast path for unsupported settings, and rebuild with a one-shot mode marker.') }
if ($factory -notmatch 'available\.sortedBy' -or $factory -notmatch 'hardwareAccelerated' -or $factory -notmatch 'softwareOnly' -or $factory -notmatch 'setMediaCodecSelector' -or $factory -match 'available\.filter\s*\{[^}]*softwareOnly') { $problems.Add('Decoder preference must order both hardware and software candidates without filtering either class out.') }
if ($diagnostics -notmatch 'appVersion=' -or $recovery -notmatch 'onVideoDecoderInitialized' -or $recovery -notmatch 'onVideoInputFormatChanged' -or $recovery -notmatch 'DECODER_ALTERNATE_FALLBACK_CONFIRMED' -or $recovery -notmatch 'VIDEO_DECODER_INITIALIZED') { $problems.Add('Playback diagnostics must identify the actual decoder and input format and confirm fallback only after a rendered first frame.') }
if ($subtitleClient -notmatch 'https://api\.opensubtitles\.com/api/v1/subtitles\?' -or $subtitleClient -notmatch 'Do not trigger account login' -or $subtitleClient -notmatch 'url\("https://\$apiHost/api/v1/download"\)' -or $subtitleClient -notmatch 'session\?\.let \{ requestBuilder\.header\("Authorization", "Bearer \$\{it\.token\}"\) \}' -or $subtitleClient -notmatch 'responseRequestId\(response\)' -or $subtitleClient -notmatch 'fetchSubtitleFile\(link\)') { $problems.Add('OpenSubtitles must preserve legacy public API-key-only search, authenticate only the download-link request, and record stage-aware HTTP diagnostics.') }
if ($recovery -notmatch 'forcePortalHandshake = rejected' -or
    $sourceMediaResolver -notmatch 'if \(forceProviderRefresh\) StalkerProvider\.forget\(source.id\)' -or
    $sourceMediaResolver -notmatch 'StalkerProvider\.shared\(source\)' -or
    $sourceMediaResolver -notmatch 'provider\.playUrl\(item\)' -or
    $sourceMediaResolver -notmatch 'provider\.vodPlayUrl\(item\)' -or
    $worker -notmatch 'shouldRetryStalker\(originalProbeUrl, parsed.url, originalProbeHeaders, parsed.headers\)' -or
    $providerRefreshRetryPolicy -notmatch 'shouldRetryStalker') { $problems.Add('Stalker 401/403 recovery must discard the stale portal session, create a fresh provider adapter, and retry only with a changed link or rotated MAG headers.') }
if ($worker -notmatch 'val wholeResource = plan\.format == OfflineStreamFormat\.PROGRESSIVE' -or $worker -notmatch 'clearTotal = !wholeResource' -or $worker -notmatch 'else 0L') { $problems.Add('HLS/DASH/SmoothStreaming progress must never use manifest Content-Length as the whole movie size.') }
if ($worker -notmatch 'SEGMENTED_PROGRESS_INDETERMINATE' -or $worker -notmatch 'percentDownloaded.*-1|KEY_PROGRESS_PERCENT to -1') { $problems.Add('Segmented VOD downloads must show indeterminate total/progress until segment completion, not false 100%.') }
if ($player -notmatch 'playerActivityResumed' -or $player -notmatch 'PlaybackTimelinePolicy\.durationMillis' -or $player -notmatch 'progressPermille') { $problems.Add('Player progress must keep a lifecycle-safe ticker and compute the playhead from current position and real/fallback duration.') }
if ($player -notmatch 'controlsHandler\.postDelayed\(this, 500L\)' -or $player -notmatch '(?s)onResume\(\).*?post\(progressTask\)') { $problems.Add('Player seek/progress ticker must restart on foreground resume and update every 500 ms.') }
if ($manager -notmatch 'ExistingWorkPolicy\.KEEP') { $problems.Add('Download work must remain independent of Activity navigation.') }

$settingsPage = ReadSource 'ui\SettingsActivity.kt'
$stringsXml = ReadProject 'app\src\main\res\values\strings.xml'
if ($settingsPage -match 'opacityValue\.text\s*=\s*"Opacity \$') { $problems.Add('SetTextI18n regression: opacity percent must use the formatted string resource.') }
if ($settingsPage -notmatch 'getString\(R\.string\.settings_opacity_percent' -or $stringsXml -notmatch 'settings_opacity_percent">Opacity %1\$d%%') { $problems.Add('Opacity label must use the locale-aware settings_opacity_percent string resource.') }
if ($settingsPage -notmatch 'import com\.techgorb\.iptv\.nativeapp\.R') { $problems.Add('SettingsActivity must explicitly import the generated app R class for the opacity resource.') }

$keepAlive = ReadSource 'ui\PlaybackKeepAliveService.kt'
$backgroundRuntime = ReadSource 'ui\PlayerBackgroundRuntime.kt'
foreach ($candidate in @(@{Name='PlaybackKeepAliveService'; Text=$keepAlive}, @{Name='PlayerBackgroundRuntime'; Text=$backgroundRuntime})) {
    if ($candidate.Text -notmatch 'import androidx\.annotation\.OptIn' -or $candidate.Text -notmatch 'import androidx\.media3\.common\.util\.UnstableApi' -or $candidate.Text -notmatch '@OptIn\(UnstableApi::class\)') {
        $problems.Add("$($candidate.Name) must use androidx.annotation.OptIn for Media3 UnstableApi; Kotlin's default @OptIn is ineffective here.")
    }
}
if (Test-Path -LiteralPath (Join-Path $root 'app\lint-baseline.xml')) { $problems.Add('Lint baselines are not permitted; fix findings instead of hiding them.') }

# 0.10.74: same-account get.php M3U -> verified Xtream API integration.
# This is part of the Windows preflight because source-level Python tests are
# not required to be installed on the user's Windows machine.
$companion = ReadSource 'provider\XtreamM3uCompanion.kt'
$capability = ReadSource 'provider\XtreamM3uApiCapability.kt'
$sourceResolver = ReadSource 'provider\SourceMediaResolver.kt'
$playlistUrls = ReadSource 'provider\PlaylistUrls.kt'
$stalkerMediaPolicy = ReadSource 'provider\StalkerMediaRequestPolicy.kt'
$backendPolicy = ReadSource 'provider\PlaybackBackendPolicy.kt'
$redirectPolicy = ReadSource 'provider\ProviderMediaRedirectPolicy.kt'
$redirectInterceptor = ReadSource 'provider\ProviderMediaRedirectInterceptor.kt'
if ($capability -notmatch 'if \(item\.url\.isNotBlank\(\)\) return item\.url' -or
    $sourceResolver -notmatch 'SourceType\.M3U' -or $sourceResolver -notmatch 'SourceType\.XTREAM' -or
    $sourceResolver -notmatch 'SourceType\.STALKER' -or
    $playlistUrls -notmatch 'x-user-agent' -or
    $stalkerMediaPolicy -notmatch 'DEFAULT_X_USER_AGENT' -or
    $worker -notmatch 'usesXtreamMediaRoute' -or
    $worker -notmatch 'item\.url\.isBlank\(\)') {
    $problems.Add('Cross-provider routing must preserve direct M3U URLs, isolate Xtream API-only rows, retain Stalker MAG media identity and share one resolver across playback/downloads.')
}
if ($backendPolicy -notmatch 'canUseLibVlc' -or $backendPolicy -notmatch 'withSourceHeaders' -or
    $backendPolicy -notmatch 'libVlcHttpHeaders = setOf\("user-agent"\)' -or
    $redirectPolicy -notmatch 'headersForRedirect' -or $redirectPolicy -notmatch 'x-user-agent' -or
    $redirectInterceptor -notmatch 'maxRedirects' -or $redirectInterceptor -notmatch 'visited' -or
    $factory -notmatch 'OkHttpDataSource\.Factory\(mediaHttpClient\)' -or
    $factory -notmatch 'ProviderMediaRedirectInterceptor' -or
    $player -notmatch 'PlaybackBackendPolicy\.withSourceHeaders' -or
    $vlcActivity -match 'http-referrer') {
    $problems.Add('Media requests must use the header-safe redirect path, keep Cookie/Authorization/Referer off cross-origin CDN hops, and never send unsupported headers through LibVLC.')
}
$catalog = ReadProject 'app\src\main\java\com\techgorb\iptv\nativeapp\data\CatalogRepository.kt'
$sourceHealth = ReadProject 'app\src\main\java\com\techgorb\iptv\nativeapp\data\SourceHealth.kt'
$downloadWorker = ReadProject 'app\src\main\java\com\techgorb\iptv\nativeapp\data\OfflineDownloadWorker.kt'
$capabilityJvmTest = Join-Path $root 'tests\run-xtream-m3u-api-capability-tests.sh'
if (-not (Test-Path -LiteralPath $capabilityJvmTest)) { $problems.Add('Same-account M3U companion capability JVM regression test is missing.') }
if ($companion -notmatch 'get\.php' -or $companion -notmatch '\["username"\]' -or
    $companion -notmatch '\["password"\]' -or $companion -notmatch 'normalizeXtreamServer' -or
    $companion -notmatch 'URLDecoder\.decode') {
    $problems.Add('M3U get.php companion parser must extract encoded username/password and normalize the Xtream API server root.')
}
if ($capability -notmatch 'getSharedPreferences\(PREFS' -or $capability -notmatch 'api_enabled_\$sourceId' -or
    $capability -notmatch 'XtreamM3uCompanion\.asXtreamSource\(source\)' -or
    $capability -notmatch 'SourceType\.M3U') {
    $problems.Add('M3U-to-Xtream capability must be persisted per source and revalidate the original get.php URL before use.')
}
if ($catalog -notmatch 'XtreamM3uCompanion\.asXtreamSource\(source\)' -or
    $catalog -notmatch 'withTimeout\(15_000L\)' -or
    $catalog -notmatch 'XtreamProvider\(m3uXtreamSource\)\.authenticate\(\)' -or
    $catalog -notmatch 'XtreamM3uApiCapability\.setApiEnabled\(db\.applicationContext\(\),\s*source,\s*useM3uXtreamApi\)' -or
    $catalog -match 'falling back to the original M3U playlist' -or
    $catalog -notmatch 'The full M3U playlist was not imported' -or
    $catalog -notmatch 'SourceMediaResolver\.resolve') {
    $problems.Add('Credentialed get.php sources must verify and use the selected Xtream catalogue, retain the previous library on API failure, and never silently import the full M3U playlist.')
}
$mobileSurfaceLayout = ReadProject 'app\src\main\res\layout\aurea_mobile_player_texture_view.xml'
$playbackFactory = ReadSource 'provider\IptvPlaybackFactory.kt'
$recoveryManager = ReadSource 'ui\PlaybackRecoveryManager.kt'
if ($player -notmatch 'aurea_mobile_player_texture_view' -or $mobileSurfaceLayout -notmatch 'app:surface_type="texture_view"' -or
    $playbackFactory -notmatch '"hardware_first"' -or $playbackFactory -notmatch 'MimeTypes\.VIDEO_H265' -or
    $playbackFactory -notmatch 'hardware=\$\{info\.hardwareAccelerated\}' -or
    $recoveryManager -notmatch 'decoderMode: String = "hardware_first"' -or
    $recoveryManager -notmatch '"hardware_first" -> "software_first"') {
    $problems.Add('Phone HEVC playback must start hardware-first, log the available HEVC decoder inventory safely, and use the GPTv50-compatible TextureView surface.')
}
if ($sourceHealth -notmatch 'XtreamM3uCompanion\.asXtreamSource\(source\)' -or
    $sourceHealth -notmatch 'XtreamProvider\(companion\)\.authenticate\(\)') {
    $problems.Add('Source connection test must recognize and validate Xtream credentials embedded in get.php M3U URLs.')
}
# 0.10.80: LibVLC is the first-choice internal player; Media3 is automatic recovery.
$mobileChoiceDialog = ReadSource 'ui\MobileChoiceDialog.kt'
$decoderPreference = ReadSource 'provider\PlayerDecoderPreference.kt'
if ($vlcActivity -notmatch 'private\s+lateinit\s+var\s+speedButton\s*:\s*TextView' -or
    $recovery -notmatch 'private\s+suspend\s+fun\s+resolveUrl\(context:\s*Context,' -or
    $recovery -notmatch 'resolveUrl\(state\.context,\s*state\.source') {
    $problems.Add('LibVLC speed control declaration and context-scoped provider URL recovery must compile.')
}
if ($gradle -notmatch 'org\.videolan\.android:libvlc-all:3\.7\.7' -or
    $manifest -notmatch 'android:name="\.ui\.VlcFallbackActivity"[^>]*android:exported="false"' -or
    $vlcActivity -notmatch 'LibVLC\(this, options\)' -or
    $vlcActivity -notmatch 'MediaPlayer\(vlc\)' -or
    $vlcActivity -notmatch 'attachViews\(videoLayout, null, true, false\)' -or
    $vlcActivity -notmatch 'PlayerDecoderPreference\.applyTo\(media, this\)' -or
    $decoderPreference -notmatch 'getString\(KEY, HARDWARE\)' -or
    $decoderPreference -notmatch 'HARDWARE -> media\.setHWDecoderEnabled\(true, true\)' -or
    $decoderPreference -notmatch 'SOFTWARE -> media\.setHWDecoderEnabled\(false, false\)' -or
    $decoderPreference -notmatch 'AUTO -> Unit' -or
    $vlcActivity -notmatch 'PlaybackDiagnostics\.record' -or
    $vlcActivity -notmatch 'returnToMedia3\("libvlc_media_error"\)' -or
    $player -notmatch 'launchPrimaryVlc\(' -or
    $player -notmatch 'primaryAttempt = true' -or
    $vlcActivity -match 'media\.addOption\(":http-referrer=') {
    $problems.Add('LibVLC must use SurfaceView output and the central Hardware/Software/Auto decoder policy, then return automatically to Media3 without forwarding Referer across redirects.')
}
if ($settingsMobile -match 'Change preferred player|PREFERRED PHONE PLAYER' -or
    $player -match 'preferred player' -or
    $settingsMobile -notmatch 'section\(page,"VIDEO DECODER"\)' -or
    $settingsMobile -notmatch 'MobileChoiceDialog\.show\(this, "Video decoder"' -or
    $settingsMobile -notmatch 'Hardware.{0,12}default' -or
    $settingsMobile -notmatch 'PlayerDecoderPreference\.SOFTWARE' -or
    $settingsMobile -notmatch 'PlayerDecoderPreference\.AUTO' -or
    $mobileChoiceDialog -notmatch 'MobileUi\.ACCENT' -or
    $mobileChoiceDialog -notmatch 'MobileUi\.STROKE') {
    $problems.Add('Phone Settings must expose the branded Hardware (default), Software and Auto decoder choices without exposing backend selection.')
}
if ($unifiedPlayerChrome -notmatch 'button\("CC"' -or
    $unifiedPlayerChrome -notmatch 'aspectButton = button\(' -or
    $unifiedPlayerChrome -notmatch '(?s)button\(\"CC\".*?callbacks\.onSubtitles' -or $unifiedPlayerChrome -notmatch '(?s)aspectButton = button\(.*?callbacks\.onAspectRatio' -or
    $player -notmatch 'UnifiedPlayerChrome\(' -or
    $vlcActivity -notmatch 'UnifiedPlayerChrome\(' -or
    $playerActionSheet -notmatch 'setColor\(MobileUi\.PANEL_OVERLAY\)' -or
    $player -notmatch 'PlayerActionSheet\(this, root\)' -or
    $vlcActivity -notmatch 'PlayerActionSheet\(this, root\)' -or
    $recoveryManager -notmatch 'Connecting') {
    $problems.Add('Both playback backends must use the same visible player chrome, subtitle/aspect controls and themed action sheet, with no backend-specific transition copy.')
}
if ($vlcActivity -notmatch 'configureGestureControls\(gestureSurface\)' -or
    $vlcActivity -notmatch 'GestureDetector' -or
    $vlcActivity -notmatch 'MotionEvent\.ACTION_MOVE' -or
    $vlcActivity -notmatch 'MotionEvent\.ACTION_UP' -or
    $vlcActivity -notmatch 'showAudioTracks' -or
    $vlcActivity -notmatch 'showVideoTracks' -or
    $vlcActivity -notmatch 'showSubtitleTracks' -or
    $vlcActivity -notmatch 'showPlaybackSpeeds' -or
    $vlcActivity -notmatch 'showSubtitleSync' -or
    $vlcActivity -notmatch 'showSubtitleSearch') {
    $problems.Add('LibVLC must expose the complete gesture surface and on-screen track, speed, subtitle import/search and synchronisation controls.')
}
$vlcAdvancedMenu = GetSourceBlock $vlcActivity 'private fun showAdvancedControls' 'private fun showVideoTracks'
if ($vlcAdvancedMenu -notmatch 'PlayerActionSheet\.Item\("Audio"' -or
    $vlcAdvancedMenu -notmatch 'PlayerActionSheet\.Item\("Subtitles"' -or
    $vlcAdvancedMenu -notmatch 'PlayerActionSheet\.Item\("Playback speed"' -or
    $vlcAdvancedMenu -notmatch 'PlayerActionSheet\.Item\("Aspect ratio' -or
    $vlcAdvancedMenu -notmatch 'if \(hasVideoTracks\).*PlayerActionSheet\.Item\("Video quality"' -or
    $vlcAdvancedMenu -notmatch 'PlayerActionSheet\.Item\("Stream information"') {
    $problems.Add('LibVLC player options must use the shared themed action sheet and expose Audio, Subtitles, Playback speed, Aspect ratio, conditional Video quality and Stream information categories.')
}
$mobileSubtitleMenu = GetSourceBlock $player 'private fun showSubtitleMenu' 'private fun importPhoneSubtitle'
$mobileSubtitleSearch = GetSourceBlock $player 'private fun showSubtitleSearchPanel' 'private fun closeSubtitleSearchPanel'
if ($mobileSubtitleMenu -notmatch 'PlayerPanelChoice\("OpenSubtitles"' -or
    $vlcActivity -notmatch 'PlayerActionSheet\.Item\("OpenSubtitles"' -or
    $mobileSubtitleSearch -notmatch 'showSharedPlayerSheet\("OpenSubtitles"' -or
    $mobileSubtitleSearch -notmatch 'IME_ACTION_SEARCH' -or
    $mobileSubtitleSearch -notmatch 'IME_FLAG_NO_EXTRACT_UI' -or
    $mobileSubtitleSearch -notmatch 'searchButton\.performClick\(\)' -or
    $settingsMobile -match 'Reset to Netflix|Default captions use white text, a subtle shadow') {
    $problems.Add('Both player paths must expose OpenSubtitles in their themed subtitle menu; Media3 search must submit from the keyboard, and subtitle reset/copy must remain clean and neutral.')
}
if (-not (Test-Path -LiteralPath $textViewImportRegression) -or
    $settingsMobile -notmatch '(?m)^import android\.widget\.TextView\s*$' -or
    $settingsMobile -notmatch 'ArrayList<TextView>' -or
    $settingsMobile -notmatch 'TextView\(this\)') {
    $problems.Add('MobileSettingsActivity must import android.widget.TextView for the font-size and subtitle-colour controls; this prevents cascading unresolved View/TextView members and lambda inference errors.')
}
if ($network -notmatch 'requestHeaders\["Range"\] = "bytes=\$\{resumePlan\.rangeStart\}-"' -or
    $resumePolicy -notmatch 'DEFAULT_OVERLAP_BYTES = 64 \* 1024L' -or
    $network -notmatch 'isUsableRangeWindow' -or
    $network -notmatch 'overlapMatches\(savedOverlap, remoteOverlap\)' -or
    $worker -notmatch 'RANGE_RESUME_ACCEPTED_OVERLAP_VERIFIED' -or
    $subtitleAppearance -notmatch 'fontSizeSp: Float = 18f' -or
    $subtitleAppearance -notmatch 'backgroundOpacityPercent: Int = 0' -or
    $subtitleAppearance -notmatch 'setApplyEmbeddedStyles\(false\)' -or
    $settingsMobile -notmatch 'Background opacity' -or
    $settingsMobile -notmatch '0% = transparent' -or
    $settingsMobile -notmatch '100% = solid background' -or
    $settingsMobile -notmatch 'Reset to default' -or
    $subtitleOverlay -notmatch 'appearance\.backgroundArgb' -or
    $subtitleOverlay -notmatch 'bottomMargin = dp\(28\)' -or
    $vlcActivity -notmatch 'freetype-background-opacity' -or
    $mobilePlayer -notmatch 'applyPendingPrimaryVlcTrackHints') {
    $problems.Add('0.10.80 must require overlap-verified range resume, shared default subtitle appearance and playback track-handoff restoration.')
}
if ($vlcActivity -notmatch 'networkCachingMs\(\): Int = if \(isLive\) 1_200 else 3_000' -or
    $factory -notmatch 'hardwareDecoderRank' -or
    $factory -notmatch 'isKnownSoftwareCodec' -or
    $factory -notmatch 'hevcDecoderInventory' -or
    $recoveryManager -notmatch 'HEVC_DECODER_INVENTORY' -or
    $unifiedPlayerChrome -notmatch 'bottomControls\.addView\(bottomShade' -or $unifiedPlayerChrome -notmatch 'overlay\.addView\(bottomControls, LinearLayout\.LayoutParams\(-1, -2\)\)' -or
    $service -notmatch 'private fun stopIfOwnerStillCurrent\(owner: Player\)' -or
    $service -notmatch 'PlayerBackgroundRuntime\.releaseIf\(owner\)' -or
    $service -notmatch 'stopIfOwnerStillCurrent\(player\)' -or
    $service -notmatch 'if \(active != null && active !== owner\)' -or
    $service -match 'else PlayerBackgroundRuntime\.release\(\)') {
    $problems.Add('0.10.80 must retain the tuned live/VOD VLC cache policy, bottom controls and owner-safe background-service teardown.')
}
# Keep this gate diagnostic: report each missing VLC-first / Media3 recovery invariant
# separately instead of hiding the failing source contract behind one compound message.
$vlcFirstContractFailures = [System.Collections.Generic.List[string]]::new()
if ($recoveryManager -notmatch 'vlcFallbackRequested = true' -or
    $player -notmatch 'takeVlcFallbackRequest\(active\)' -or
    $player -notmatch 'launchVlcFallback\(active, source, item, kind, error\)') {
    $vlcFirstContractFailures.Add('Media3 compatibility fallback request/consumer is missing.')
}
if ($recoveryManager -notmatch 'classification=unsupported_setting' -or
    $recoveryManager -notmatch 'unsupported_setting_fast_path' -or
    $recoveryManager -notmatch 'hardware_first" -> "software_first' -or
    $recoveryManager -notmatch 'DECODER_ALTERNATE_FALLBACK_REQUESTED' -or
    $recoveryManager -notmatch 'software_decoder_fallback_pending_') {
    $vlcFirstContractFailures.Add('Media3 codec diagnostics or hardware/software decoder recovery ordering is missing.')
}
if ($recoveryManager -notmatch 'cancelDecoderRetryForAlternateLiveFormat' -or
    $recoveryManager -notmatch 'DECODER_ALTERNATE_FALLBACK_CANCELLED' -or
    $player -notmatch 'if \(tryNextLiveFormat\(\)\) \{' -or
    $player -notmatch 'cancelDecoderRetryForAlternateLiveFormat\(active\)' -or
    $player -notmatch 'PlayerBackgroundRuntime\.updateResolvedUrl\(active,\s*resolvedPlaybackUrl\)') {
    $vlcFirstContractFailures.Add('A successful alternate Live TV format must cancel the pending decoder retry and update the retained URL before background recovery.')
}
if ($player -notmatch 'RESULT_RETRY_WITH_MEDIA3' -or
    $player -notmatch 'forceMedia3ForCurrentItem' -or
    $player -notmatch '!backgroundAllowed' -or
    $player -notmatch 'launchPrimaryVlc\(' -or
    $vlcActivity -notmatch 'returnToMedia3\("libvlc_media_error"\)' -or
    $vlcActivity -notmatch 'primaryStartupTimeout') {
    $vlcFirstContractFailures.Add('Ordinary foreground playback must try LibVLC first and retry the same item through Media3 after a primary VLC failure.')
}
if ($mobilePlayer -notmatch 'cacheKey = retained\.cacheKey' -or
    $mobilePlayer -notmatch 'cacheKey = activeOfflineCacheKey' -or
    $service -notmatch 'cacheKey = active\.cacheKey') {
    $problems.Add('All foreground, replacement and background PlaybackRecoveryManager owners must receive the existing custom cache key.')
}
if ($recoveryManager -notmatch 'cacheBackedOffline' -or
    $player -notmatch 'activeOfflineCacheId' -or
    $player -notmatch 'offlineCacheId = activeOfflineCacheId\.takeIf' -or
    $player -notmatch 'offlineFilePlayback = isOfflinePlayback && activeOfflineCacheId\.isBlank\(\)' -or
    $player -notmatch 'cacheBackedOffline = activeOfflineCacheId\.isNotBlank\(\)' -or
    $playerRuntime -notmatch 'val offlineCacheId: String') {
    $vlcFirstContractFailures.Add('Encrypted CACHE namespace must survive Media3 retry, Activity retention and file/cache routing.')
}
if ($recoveryManager -notmatch 'blockVlcFallbackForBackground' -or
    $recoveryManager -notmatch 'if \(codecFailure \|\| unsupportedDecodeFormat\)' -or
    $recoveryManager -notmatch 'BackgroundPlaybackPreferences\.enabled\(state\.context,\s*state\.source\.id,\s*state\.item\.kind,\s*state\.item\.categoryId\)' -or
    $recoveryManager -notmatch 'VLC_FALLBACK_BLOCKED_BACKGROUND' -or
    $recoveryManager -notmatch 'codecFailure \|\| unsupportedDecodeFormat' -or
    $recoveryManager -notmatch 'reason=cache_only_decoder_modes_exhausted' -or
    $recoveryManager -notmatch 'decoderModesExhausted=true' -or
    $recoveryManager -notmatch 'unsupportedSetting\) "software_first"') {
    $vlcFirstContractFailures.Add('Background and encrypted-cache playback must keep Media3, allow its alternate decoder retry first, then block engine handoff after exhaustion.')
}
if ($service -notmatch 'PlaybackRecoveryManager\.takeSoftwareFallbackRequest\(failed\)' -or
    $service -notmatch 'decoder_mode_pending_\$\{active\.source\.id\}' -or
    $service -notmatch 'retryBackgroundMedia3Decoder\(failed\)' -or
    $service -notmatch 'IptvPlaybackFactory\.create\(' -or
    $service -notmatch 'offlineCacheId = active\.offlineCacheId\.takeIf' -or
    $service -notmatch 'offlineFilePlayback = active\.offline && active\.offlineCacheId\.isBlank\(\)' -or
    $service -notmatch 'PlayerBackgroundRuntime\.keep\(' -or
    $service -notmatch 'attachSession\(replacement\)' -or
    $service -notmatch 'recoveryScope\.cancel\(\)' -or
    $service -notmatch 'BackgroundPlaybackPreferences\.enabled\(context, active\.source\.id, active\.kind, active\.item\.categoryId\)') {
    $vlcFirstContractFailures.Add('Background service must consume pending Media3 decoder retries, rebuild the same owner/cache session, reattach system controls and avoid starting when background playback is disabled.')
}
if ($vlcActivity -notmatch 'text = "Connecting' -or
    $vlcActivity -notmatch 'MediaPlayer\.Event\.Opening -> setStatus\("Connecting' -or
    $vlcActivity -match 'Connecting to stream|Opening (VLC|Media3) playback engine' -or
    $recoveryManager -notmatch 'Connecting') {
    $vlcFirstContractFailures.Add('Both playback paths must use neutral connection status without backend-specific transition copy.')
}
foreach ($contractFailure in $vlcFirstContractFailures) {
    $problems.Add("VLC-first / Media3 recovery contract: $contractFailure")
}
if (-not (Test-Path -LiteralPath (Join-Path $root 'tests\check-0.10.77-automatic-player-management.py'))) {
    $problems.Add('Automatic playback management regression test is missing.')
}
if (-not (Test-Path -LiteralPath (Join-Path $root 'tests\check-0.10.80-playback-recovery-cache-key.py'))) { $problems.Add('PlaybackRecoveryManager custom cache-key compiler regression test is missing.') }
if (-not (Test-Path -LiteralPath (Join-Path $root 'tests\check-0.10.80-vlc-first-policy.py'))) {
    $problems.Add('Deep VLC-first, background and encrypted-cache recovery regression test is missing.')
}
if (-not (Test-Path -LiteralPath (Join-Path $root 'tests\check-0.10.77-libvlc-api36-build-compatibility.py'))) {
    $problems.Add('LibVLC API 36 build compatibility regression test is missing.')
}
if (-not (Test-Path -LiteralPath (Join-Path $root 'tests\check-0.10.77-kotlin-compile-fixes.py'))) {
    $problems.Add('0.10.80 Kotlin compiler-fix regression test is missing.')
}
if (-not (Test-Path -LiteralPath (Join-Path $root 'tests\check-0.10.78-player-performance-background-isolation.py'))) {
    $problems.Add('0.10.80 playback-performance/background-isolation regression test is missing.')
}
if (-not (Test-Path -LiteralPath (Join-Path $root 'tests\check-0.10.79-xtream-media-location-recovery.py'))) {
    $problems.Add('0.10.80 Xtream authoritative media-location regression test is missing.')
}
if (-not (Test-Path -LiteralPath (Join-Path $root 'tests\check-0.10.80-download-resume-hevc-subtitle.py'))) {
    $problems.Add('0.10.80 download-resume, HEVC and subtitle-appearance regression test is missing.')
}
if (-not (Test-Path -LiteralPath (Join-Path $root 'tests\check-0.10.80-ott-ui-vlc-controls.py'))) {
    $problems.Add('0.10.80 native OTT UI / cross-engine player controls regression test is missing.')
}
if (-not (Test-Path -LiteralPath (Join-Path $root 'licenses\LGPL-2.1.txt')) -or
    -not (Test-Path -LiteralPath (Join-Path $root 'THIRD-PARTY-NOTICES.md')) -or
    -not (Test-Path -LiteralPath (Join-Path $root 'app\src\main\assets\licenses\LGPL-2.1.txt'))) {
    $problems.Add('LibVLC LGPL-2.1 licence and third-party notices must accompany the source and app assets.')
}
if ($downloadWorker -notmatch 'XtreamM3uApiCapability\.providerSource\(applicationContext,\s*source\)' -or
    $downloadWorker -notmatch 'usesXtreamApi' -or
    $downloadWorker -notmatch 'CatalogRepository\(db\)\.resolve\(source,\s*item\)') {
    $problems.Add('Offline downloads must resolve verified M3U companion sources through the Xtream API media route.')
}
$gradle = ReadProject 'app\build.gradle.kts'
# 0.10.80 R4.8 player controls, favourites and portrait VOD layout.
$mobileHome = ReadSource 'ui\MobileHomeActivity.kt'
$mobileLibrary = ReadSource 'ui\MobileLibraryActivity.kt'
$mobileAllLibrary = ReadSource 'ui\MobileAllLibraryActivity.kt'
$mobileVodDetails = ReadSource 'ui\MobileVodDetailsActivity.kt'
$mobileLive = ReadSource 'ui\MobileLiveActivity.kt'
$contentActions = ReadSource 'ui\ContentActions.kt'
$heartGlyph = [string][char]0x2665
$outlineHeartGlyph = [string][char]0x2661
$tvUi = ReadSource 'ui\TvUi.kt'
$vodRails = ReadSource 'ui\VodRailsAdapter.kt'
if ($mobilePlayer -notmatch 'isPortraitCompactPlayer' -or $mobilePlayer -notmatch 'applyResponsivePlayerLayout' -or $mobilePlayer -notmatch 'toggleRotationLock' -or $mobilePlayer -notmatch 'toggleFullscreen' -or
    $vlcActivity -notmatch 'isPortraitCompactPlayer' -or $vlcActivity -notmatch 'applyResponsivePlayerLayout' -or $vlcActivity -notmatch 'toggleRotationLock' -or $vlcActivity -notmatch 'toggleFullscreen' -or
    $manifest -match 'android:name="\.ui\.(MobilePlayerActivity|VlcFallbackActivity)"[^>]*screenOrientation="sensorLandscape"' -or
    $unifiedPlayerChrome -notmatch 'onToggleRotationLock' -or $unifiedPlayerChrome -notmatch 'onToggleFullscreen' -or
    $unifiedPlayerChrome -notmatch 'fun setCompactMode\(' -or $unifiedPlayerChrome -notmatch 'fullscreenButton') {
    $problems.Add('R4.8 portrait VOD window, responsive landscape fullscreen, rotation lock and fullscreen controls must exist on both playback backends.')
}
if ($subtitleAppearance -notmatch 'KEY_TEXT_COLOR' -or $subtitleAppearance -notmatch 'textColors' -or
    $mobilePlayer -notmatch 'showSubtitlePlayerSettings' -or $mobilePlayer -notmatch 'showSubtitleSyncFloater' -or
    $vlcActivity -notmatch 'showSubtitlePlayerSettings' -or $vlcActivity -notmatch 'showSubtitleSync\(' -or
    $mobilePlayer -notmatch 'showSubtitleTextColors' -or $vlcActivity -notmatch 'showSubtitleTextColors') {
    $problems.Add('R4.8 in-player subtitle sync, font size and text colour controls must remain available on both player paths, with Media3 timing limitations communicated.')
}
if ($contentActions -notmatch 'Remove from favourites' -or $contentActions -notmatch 'Add to favourites' -or
    $mobileHome -notmatch ([regex]::Escape($heartGlyph)) -or $mobileHome -notmatch ([regex]::Escape($outlineHeartGlyph)) -or
    $mobileLibrary -notmatch ([regex]::Escape($heartGlyph)) -or $mobileLibrary -notmatch ([regex]::Escape($outlineHeartGlyph)) -or
    $mobileAllLibrary -notmatch ([regex]::Escape($heartGlyph)) -or $mobileAllLibrary -notmatch ([regex]::Escape($outlineHeartGlyph)) -or
    $mobileVodDetails -notmatch ([regex]::Escape($heartGlyph)) -or $mobileVodDetails -notmatch ([regex]::Escape($outlineHeartGlyph)) -or
    $mobileLive -notmatch ([regex]::Escape($heartGlyph)) -or $mobileLive -notmatch 'toggleFavorite' -or
    $tvUi -notmatch 'cornerActionIcon' -or $tvUi -notmatch ([regex]::Escape($heartGlyph)) -or $vodRails -notmatch 'onFavoriteLongPress') {
    $problems.Add('R4.8 favourite controls must use compact heart badges, with long-press add/remove actions across Home, catalogue and VOD rails.')
}
# R4.13 Minimal Dark replaces the older R4.8 category-card grid with the prototype's
# lightweight clean-list navigation. Keep the actual category pages and native routing.
if ($settingsMobile -notmatch 'addCategoryRow\(' -or
    $settingsMobile -notmatch 'MobileUi\.text\(this, "Make it yours", 10f, true\)' -or
    $settingsMobile -notmatch 'MobileUi\.text\(this, "Settings", 26f, true\)' -or
    $settingsMobile -notmatch 'openCategory\(host\)' -or
    $settingsMobile -notmatch 'createCategoryPage\("Connections"' -or
    $settingsMobile -notmatch 'createCategoryPage\("Downloads & storage"' -or
    $settingsMobile -notmatch 'createCategoryPage\("Library & artwork"' -or
    $settingsMobile -notmatch 'createCategoryPage\("Subtitles"' -or
    $settingsMobile -notmatch 'createCategoryPage\("Playback"' -or
    $settingsMobile -notmatch 'createCategoryPage\("Security & privacy"') {
    $problems.Add('R4.13 Minimal Dark Settings must retain its native clean-list navigation and all six existing Settings sections.')
}
if (-not (Test-Path -LiteralPath (Join-Path $root 'tests\check-0.10.80-r4.8-player-ux.py'))) {
    $problems.Add('R4.8 player UX source regression guard is missing.')
}

# R4.9: independent category background policy, Android Auto media-library controls and cross-season auto-next.
if ($backgroundPreferences -notmatch 'fun enabled\(context: Context, sourceId: Long, kind: Kind, categoryId: String\?\)' -or
    $backgroundPreferences -notmatch 'fun setCategoryOverride\(' -or
    $backgroundPreferences -notmatch 'fun clearCategoryOverride\(' -or
    $backgroundPreferences -notmatch 'fun categoryOverrides\(' -or
    $settingsMobile -notmatch 'addBackgroundCategoryOverrides\(' -or
    $settingsMobile -notmatch 'Following default' -or
    $settingsMobile -notmatch 'stopForCategory\(' -or
    $playerRuntime -notmatch 'setPlayerUiVisible\(' -or
    $player -notmatch 'PlayerBackgroundRuntime\.setPlayerUiVisible\(true\)' -or
    $onStop -notmatch 'PlayerBackgroundRuntime\.setPlayerUiVisible\(false\)') {
    $problems.Add('Background playback must use independent source/category overrides and only stop the disabled category; the player UI visibility handoff must be guarded.')
}
if ($service -notmatch 'MediaLibraryService' -or
    $service -notmatch 'MediaLibrarySession\.Builder' -or
    $service -notmatch 'onGetLibraryRoot' -or
    $service -notmatch 'onGetChildren' -or
    $service -notmatch 'resolveRequestedLiveChannel' -or
    $service -notmatch 'BackgroundPlaybackPreferences\.enabled\(applicationContext, source\.id, Kind\.LIVE, it\.id\)' -or
    $service -notmatch 'requestLiveChannelStep\(1\)' -or
    $service -notmatch 'requestLiveChannelStep\(-1\)' -or
    $service -notmatch 'COMMAND_SEEK_TO_NEXT' -or $service -notmatch 'COMMAND_SEEK_TO_PREVIOUS' -or
    $service -notmatch 'COMMAND_SEEK_FORWARD' -or $service -notmatch 'COMMAND_SEEK_BACK' -or
    $service -notmatch 'isPlayerUiVisible') {
    $problems.Add('Android Auto must browse enabled Live TV sources/categories only, play only enabled channels, expose live next/previous plus seek controls for seekable VOD, and preserve the player-UI visibility guard.')
}
if ($factory -notmatch 'setSeekBackIncrementMs\(10_000L\)' -or $factory -notmatch 'setSeekForwardIncrementMs\(10_000L\)' -or
    $manifest -notmatch 'androidx\.media3\.session\.MediaLibraryService' -or
    $manifest -notmatch 'android\.media\.browse\.MediaBrowserService' -or
    $manifest -notmatch 'BIND_MEDIA_BROWSER_SERVICE' -or
    (ReadProject 'app\src\main\res\xml\automotive_app_desc.xml') -notmatch '<uses name="media"') {
    $problems.Add('MediaSession must use 10-second VOD seek increments and the Android Auto MediaLibraryService manifest registration.')
}
if ($autoNextResolver -notmatch 'episodesForSeries\(' -or
    $autoNextResolver -notmatch 'stalkerSeasons\(' -or
    $autoNextResolver -notmatch 'stalkerEpisodePages\(' -or
    $autoNextResolver -notmatch 'repository\.episodes\(source, series\)' -or
    $autoNextResolver -notmatch 'SeasonEpisodeOrder\.nextAfter' -or
    $autoNextResolver -notmatch 'SeasonEpisodeOrder\.nextConsecutiveAfter' -or
    $autoNextResolver -notmatch 'isCompleteSequenceSet' -or
    $autoNextResolver -notmatch 'isCompleteStalkerSeason' -or
    $autoNextResolver -notmatch 'AutoNextEpisodeGuard' -or
    $seriesDatabase -notmatch 'fun episodesForSeries\(' -or
    $seasonOrder -notmatch 'fun isAfter\(' -or
    $mobilePlayer -notmatch 'AutoNextEpisodeResolver\.findNext' -or
    $vlcActivity -notmatch 'AutoNextEpisodeResolver\.findNext' -or
    $service -notmatch 'AutoNextEpisodeResolver\.findNext' -or
    $player -notmatch 'AutoNextEpisodeResolver\.findNext' -or
    $tvPreferences -notmatch 'fun autoNextEpisode\(' -or
    $settingsMobile -notmatch 'Auto-play next episode' -or
    $settingsBackup -notmatch 'backgroundCategoryOverrides' -or
    $settingsBackup -notmatch 'optBoolean\("autoNextEpisode", false\)') {
    $problems.Add('Auto-next must be optional, one-shot and shared across phone/VLC/background owners, and resolve season-first episodes across provider seasons with backward-compatible settings backup.')
}
if (-not (Test-Path -LiteralPath (Join-Path $root 'tests\check-0.10.80-r4.9-background-android-auto-autonext.py')) -or
    -not (Test-Path -LiteralPath (Join-Path $root 'tests\run-season-episode-order-autonext-tests.sh'))) {
    $problems.Add('R4.9 category background, Android Auto, and cross-season auto-next regression tests are missing.')
}
if ($gradle -notmatch 'media3-session:1\.5\.1') { $problems.Add('Media3 Session module must be pinned to the project Media3 version 1.5.1.') }
if ($gradle -notmatch 'media3-exoplayer-rtsp:1\.5\.1') { $problems.Add('Media3 RTSP module must be pinned to the same version as the other Media3 modules.') }
if ($gradle -notmatch 'applicationId\s*=\s*"com\.techgorb\.iptvplayer\.native"' -or $gradle -notmatch 'versionCode\s*=\s*181' -or $gradle -notmatch 'versionName\s*=\s*"0\.10\.86"') { $problems.Add('Application ID or release identity changed unexpectedly; expected 0.10.86 / code 181.') }
if ($problems.Count) { Write-Host 'PHONE REGRESSION PREFLIGHT FAILED:' -ForegroundColor Red; $problems | ForEach-Object { Write-Host " - $_" -ForegroundColor Red }; exit 1 }
Write-Host 'PASS: screen-on/timeline, persistent media-session and mini-player across phone screens, HTTP stream recovery/cache, redacted playback diagnostics/copy, per-source playback headers, episode jump navigation, background playback handoff, search ordering/Home search-field retention, FTS fallback, Stalker category repair, download queue/progress/pause/resume, redacted download diagnostics, player picture-size placement, per-category sort, categorized Settings, compact subtitle actions, per-source manual/automatic refresh, same-account get.php-to-Xtream API authentication/catalogue/playback/download routing without silently importing all M3U content, hardware/software/auto decoder preference (hardware default), LibVLC-first/Media3 fallback, cross-engine video/audio/subtitle handoff, Media3 TextureView and LibVLC SurfaceView playback, 4K buffering, subtitle appearance TextView imports, portrait VOD mini-player and landscape fullscreen, orientation lock, fullscreen toggle, heart favourites with long-press removal, player subtitle sync/font/colour controls, icon-based aspect-ratio selection and Settings category cards, independent source/category background playback, Android Auto Live TV browsing and channel transport, 10-second VOD seeking, cross-season auto-next across VLC/Media3/background service, and update identity preflight.' -ForegroundColor Green

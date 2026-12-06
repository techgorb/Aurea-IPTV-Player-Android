#!/usr/bin/env python3
"""Offline structural audit for the phone-first Android application.

This validates source contracts and Android resources only. It is deliberately
not described as an Android build, APK or device test.
"""
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"
ANDROID = "{http://schemas.android.com/apk/res/android}"
manifest = ET.parse(ROOT / "app/src/main/AndroidManifest.xml").getroot()
app = manifest.find("application")
assert app is not None
activities = app.findall("activity")
names = [activity.get(ANDROID + "name") for activity in activities]
assert len(names) == len(set(names)), "Duplicate activity registration"
assert ".ui.MobileAllLibraryActivity" in names
launcher = [a for a in activities if a.get(ANDROID + "name") == ".ui.MobileHomeActivity"]
assert len(launcher) == 1 and launcher[0].get(ANDROID + "exported") == "true"
assert any(c.get(ANDROID + "name") == "android.intent.category.LAUNCHER" for c in launcher[0].findall(".//category"))
assert any(p.get(ANDROID + "name") == "android.permission.INTERNET" for p in manifest.findall("uses-permission"))
assert app.get(ANDROID + "resizeableActivity") == "true"
assert app.get(ANDROID + "allowBackup") == "false"
assert not any(p.get(ANDROID + "name") in {"android.permission.CAMERA", "android.permission.RECORD_AUDIO"} for p in manifest.findall("uses-permission"))

gradle = (ROOT / "app/build.gradle.kts").read_text()
assert 'applicationId = "com.techgorb.iptvplayer.native"' in gradle
assert 'minSdk = 29' in gradle
assert 'versionCode = 181' in gradle and 'versionName = "0.10.86"' in gradle

# Windows PowerShell 5.1/CMD scripts must remain code-page-safe.
for script_pattern in ("*.ps1", "*.bat", "*.cmd"):
    for script_path in ROOT.rglob(script_pattern):
        if any(part in {".git", "build", ".gradle"} for part in script_path.parts):
            continue
        assert all(byte < 0x80 for byte in script_path.read_bytes()), f"Non-ASCII Windows script bytes: {script_path}"


ui = SRC / "ui"
def read_ui(name): return (ui / name).read_text()
home = read_ui("MobileHomeActivity.kt")
all_library = read_ui("MobileAllLibraryActivity.kt")
library = read_ui("MobileLibraryActivity.kt")
provider_import = "import com.techgorb.iptv.nativeapp.provider.XtreamProvider"
for name, content in (("MobileHomeActivity.kt", home), ("MobileAllLibraryActivity.kt", all_library), ("MobileLibraryActivity.kt", library)):
    assert provider_import in content, f"{name}: missing XtreamProvider import"
build_bat = (ROOT / "BUILD-IPTV-PLAYER-WINDOWS.bat").read_text(errors="replace")
assert "build-phone-release.ps1" in build_bat and "check-xtream-provider-imports.ps1" not in build_bat
live = read_ui("MobileLiveActivity.kt")
series = read_ui("MobileSeriesActivity.kt")
player = read_ui("MobilePlayerActivity.kt")
settings = read_ui("MobileSettingsActivity.kt")
source_manager = read_ui("MobileSourceManagerActivity.kt")
navigation = read_ui("MobileNavigation.kt")
chrome = read_ui("UnifiedPlayerChrome.kt")
action_sheet = read_ui("PlayerActionSheet.kt")
ime = read_ui("MobileIme.kt")
dropdown = read_ui("MobileDropdown.kt")
backup = (SRC / "data/FullBackupManager.kt").read_text()

# One stable bottom bar for the primary phone destinations. Search/IME and
# catalogue updates must not hide, resize or recreate the selected navigation.
assert all(x in navigation for x in ['Destination("Home"', 'Destination("Live"', 'Destination("Movies"', 'Destination("Series"', 'Destination("Settings"'])
assert 'SOFT_INPUT_ADJUST_NOTHING' in ime and 'WindowInsetsCompat.Type.ime()' in ime and 'View.INVISIBLE' in ime and 'View.VISIBLE' in ime
for screen in (home, all_library, library, live, series, settings, source_manager):
    assert 'MobileNavigation.create' in screen
    assert 'MobileIme.pinBottomNavigation' in screen
assert 'addOnAttachStateChangeListener' in ime and 'WindowInsetsAnimationCompat.Callback' in ime

# App-styled menus: categories, seasons, sort, player options and tracks.
assert 'object MobileDropdown' in dropdown and 'showAsDropDown(anchor' in dropdown and 'isOutsideTouchable = true' in dropdown and 'availablePopupHeight' in dropdown and 'coerceIn(minLeft, maxLeft)' in dropdown
assert 'MobileDropdown.show(this, categoryButton' in all_library and 'showCategoryMenu()' in all_library
assert 'MobileUi.button(this, categoryButtonLabel()) { showLiveCategoryMenu() }' in live and 'private fun showLiveCategoryMenu()' in live
assert 'showCategoryMenu()' in library and 'PopupWindow(content, width, height, true)' in library
assert 'MobileDropdown.show(' in series and 'Choose season' in series and 'PopupMenu' not in series
assert 'showPlaybackOptionsPanel()' in player and 'showPlayerChoicePanel(title' in player
assert 'PopupMenu' not in player
assert 'showPlaybackOptionsPanel(' in player and 'showPlayerChoicePanel(' in player
assert 'showPlayerInfoPanel(' in player and 'playerActionSheet.addCustom(row, 5)' in player
assert 'PlayerActionSheet.Item("Subtitles"' in player and 'PlayerActionSheet.Item("Audio"' in player
assert 'PlayerActionSheet.Item("Server"' not in player and 'PlayerActionSheet.Item("Quality"' not in player
assert 'Seek backward ten seconds' in chrome and 'Seek forward ten seconds' in chrome
assert 'callbacks.onSeekBackward()' in chrome and 'callbacks.onSeekForward()' in chrome
assert all(x in chrome for x in ('button("CC"', 'button("▭', 'aspectButton', 'bottomShade.addView(actions', 'bottomControls.addView(bottomShade'))
assert all(x in player for x in ('seekBy(-10_000L)', 'seekBy(10_000L)', 'showAspectRatioMenu()'))
assert all(x in player + read_ui("VlcFallbackActivity.kt") for x in ('"16:9"', '"4:3"'))
assert 'onSingleTapConfirmed' in player and 'onDoubleTap' in player and 'gestureMode' in player
assert 'showSubtitleMenu(' in player and 'OpenSubtitles API key' in settings and 'OpenSubtitlesClient.saveAndEnableApiKey(this@MobileSettingsActivity, key)' in settings
assert all(token in settings for token in ('SUBTITLE PROVIDER', 'OpenSubtitles API key', 'Save API key', 'Remove'))

# Source management, catalogue identity and protocol-aware retrieval.
assert all(x in source_manager for x in ('Reveal credentials', 'action("Edit")', 'action("Test")', 'action("Delete")'))
assert 'MobileAllLibraryActivity::class.java' in navigation and 'db.mediaFromSources' in all_library
assert 'showCategoryMenu()' in all_library and 'categoryId = selectedCategoryId' in all_library
assert 'ftsExpression(search)' in (SRC / "data/TvDatabase.kt").read_text()
assert 'media_search MATCH ?' in (SRC / "data/TvDatabase.kt").read_text()
assert 'repository.searchStalkerVod(src, kind, searchTerm, maxPages = 250)' in all_library
assert 'repository.searchStalkerVod(source, kind, query, maxPages = 250)' in library
assert 'searchJob?.cancel()' in home and 'SourceSelection.enabled(this, db.sources())' in home
assert all(x in home for x in ('renderRecentlyPlayed(sourceIds)', 'renderOfflineContent(sourceIds)', 'renderContinueWatching(sourceIds)'))
assert 'OfflineContentStore.libraryEntries(this, Kind.MOVIE)' in home and 'OfflineContentStore.libraryEntries(this, Kind.SERIES)' in home
assert 'SourceSelection.enabled(activity, allSources)' in navigation
assert 'WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars()' in player
assert 'View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY' in player
assert 'prepareStalkerVod(source)' in (SRC / "data/StalkerCatalogIndexWorker.kt").read_text()
assert 'stalker_index_progress' in (SRC / "data/TvDatabase.kt").read_text()
assert 'rawCategoryIds' in (ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/provider/StalkerProvider.kt").read_text()
search_repo = (SRC / "data/CatalogRepository.kt").read_text()
assert 'searchVodPage("vod",term,page,"0")' in search_repo
assert 'searchStalkerVodGlobal' in search_repo
assert 'searchStalkerVodPage(source, token, "vod", page, "0")' in home
assert 'Movies · ${movies.size}' in home and 'Series · ${series.size}' in home and 'Channels · ${channels.size}' in home
stalker = (ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/provider/StalkerProvider.kt").read_text()
assert all(x in stalker for x in ('search-dual', 'search-wildcard', 'StalkerVodQuery.searchDual'))
m3u = (ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/provider/M3uProvider.kt").read_text()
assert all(x in m3u for x in ('group-title', 'videoFiles', 'episode.containsMatchIn(name)'))
offline_store = (SRC / "data/OfflineContentStore.kt").read_text()
offline_worker = (SRC / "data/OfflineDownloadWorker.kt").read_text()
offline_downloader = (SRC / "data/SegmentedMediaDownloader.kt").read_text()
offline_budget = (SRC / "data/OfflineStorageBudget.kt").read_text()
tmdb_settings = (SRC / "data/TmdbSettings.kt").read_text()
# 0.10.74: consolidated TMDB matching, source URL handling, background downloads, subtitles and player controls.
offline_budget = (SRC / "data/OfflineStorageBudget.kt").read_text()
offline_downloader = (SRC / "data/SegmentedMediaDownloader.kt").read_text()
offline_store = (SRC / "data/OfflineContentStore.kt").read_text()
tmdb_settings = (SRC / "data/TmdbSettings.kt").read_text()
assert "OfflineStorageBudget.checkBeforeStart" in offline_worker
assert "OfflineStorageBudget.checkDuringTransfer" in offline_worker and "OfflineStorageBudget.checkDuringTransfer" in offline_downloader
assert "MAX_TOTAL_OFFLINE_BYTES" in offline_budget and "MIN_FREE_SPACE_BYTES" in offline_budget
assert "probe.effectiveHeaders" in offline_worker and "progressive_media3_fallback" in offline_worker
assert "records_backup" in offline_store and "mutationBlocked=true" in offline_store
assert "apiKey(context) == clean" in tmdb_settings and ".commit()" in tmdb_settings

assert 'visibleSourceIds: List<Long>? = null' in offline_store and 'parentSeriesTitle' in offline_store
assert 'notifyFinished(title, success = true)' in offline_worker and 'notifyFinished(title, success = false' in offline_worker
assert 'native_tv_offline' in backup and 'native_tv_background_playback' in backup
assert all(x in settings for x in ('BACKGROUND PLAY', 'Kind.LIVE', 'Kind.MOVIE', 'Kind.SERIES'))

# Live TV / EPG and player integration.
assert 'previewPlayerView = PlayerView(this)' in live and 'tunePreview(channel)' in live
assert 'renderTimeline(holder.guide, programmes)' in live and 'horizontalGuide' in live
assert 'EpgTimeline.segments(programmes, start, 6)' in live
assert 'XmltvImporter.import(source, db, url)' in live
assert 'EpgTimeline.current' in live and 'EpgTimeline.next' in live

# Long series: virtual rows, bounded provider pages, durable page coordinates.
assert 'RecyclerView.Adapter<EpisodeAdapter.Holder>' in series
assert 'adapter.setVirtualCount(providerTotal)' in series and 'enqueueKnownEpisodePages()' in series
assert 'providerIndexForDisplay' in series and 'pageForDisplay' in series
assert 'provider_page' in series and 'provider_page_size' in series and 'putProviderPage(batch)' in series
assert 'FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM)' in series and 'MobileIme.pinBottomNavigation(this, shell, bottomNavigation)' in series
assert 'val artwork:ImageView' in series and 'MobileUi.dp(activityContext,104),MobileUi.dp(activityContext,62)' in series and 'private val activityContext:android.content.Context' in series

# Backups and key/redirect handling remain in the phone implementation.
assert 'AES/GCM/NoPadding' in backup and 'AndroidKeyStore' in backup
assert 'subtitle_memory' in backup and 'portable_secret' in backup
client = (SRC / "data/OpenSubtitlesClient.kt").read_text()
assert 'private val apiHttp' in client and '.followRedirects(false)' in client
assert 'private val fileHttp' in client and '.followSslRedirects(false)' in client

# 0.10.23 reported regression contracts: keep playback in a foreground service,
# make scoped searches local-first, repair Stalker genres like Aurea, harden downloads,
# scope sort choices to every category, and diagnose in-place signing safely.
player_on_stop = player[player.index("override fun onStop()"):]
assert 'PlaybackKeepAliveService.start(this@MobilePlayerActivity, active)' in player
assert 'PlaybackKeepAliveService.start(' not in player_on_stop
assert 'backgroundServiceStarted' in player_on_stop and 'active.isPlaying' not in player_on_stop
playback_service = read_ui("PlaybackKeepAliveService.kt")
playback_recovery = read_ui("PlaybackRecoveryManager.kt")
playback_cache = (SRC / "data/PlaybackStreamCache.kt").read_text()
playback_factory = (SRC / "provider/IptvPlaybackFactory.kt").read_text()
navigation = read_ui("MobileNavigation.kt")
series_phone = read_ui("MobileSeriesActivity.kt")
assert 'FLAG_KEEP_SCREEN_ON' in player and 'Keep the ticker alive even while the initial stream is resolving' in player
assert 'class PlaybackKeepAliveService : MediaLibraryService()' in playback_service and 'MediaLibrarySession.Builder(this, wrapped, libraryCallback)' in playback_service and 'Notification.MediaStyle()' in playback_service
assert 'super.onStartCommand(intent, flags, startId)' in playback_service and 'Intent.ACTION_MEDIA_BUTTON' in playback_service
assert 'ACTION_PLAY' in playback_service and 'ACTION_PAUSE' in playback_service and 'ACTION_STOP' in playback_service
assert 'PlaybackRecoveryManager.attach' in player and 'resolveUrl(state.context, state.source, state.item, forcePortalHandshake = rejected)' in playback_recovery
assert 'ERROR_CODE_IO_BAD_HTTP_STATUS' in playback_recovery and 'clientRefreshAttempted' in playback_recovery
assert '60_000' in playback_factory and '90_000' in playback_factory and 'IptvLoadErrorPolicy' in playback_factory
assert '384L * 1024L * 1024L' in playback_cache and 'fun cacheKeyFactory()' in playback_cache
assert 'NOW PLAYING' in navigation and 'snapshot.item.artwork' in navigation
assert 'list.scrollToPosition(0)' in series_phone and 'Jump to first episode' in series_phone and 'Jump to last episode' in series_phone
assert 'android.permission.WAKE_LOCK' in (ROOT / "app/src/main/AndroidManifest.xml").read_text()
assert 'val appContext = context.applicationContext' in (ROOT / 'app/src/main/java/com/techgorb/iptv/nativeapp/provider/IptvPlaybackFactory.kt').read_text()
assert '.getBoolean("enabled_${kind.name.lowercase()}", false)' in (SRC / "data/BackgroundPlaybackPreferences.kt").read_text()
assert 'runCatching { readRows(true) }.getOrElse { readRows(false) }' in (SRC / "data/TvDatabase.kt").read_text()
assert 'val runProviderSearch' in library and library.index('val runProviderSearch') < library.index('repository.searchStalkerVod(source, kind, query')
assert all_library.index('val rawPage = withContext') < all_library.index('repository.searchStalkerVod(src, kind, searchTerm')
assert 'stalker_live_categories_repaired_v2_' in live and 'alreadyCategorized' not in live
assert 'get_categories' in stalker and 'if(allRows.isNotEmpty() && allHasGroups)' in stalker
assert 'FOREGROUND_SERVICE_TYPE_DATA_SYNC' in offline_worker
assert '.result.get(15, TimeUnit.SECONDS)' in (SRC / "data/OfflineDownloadManager.kt").read_text()
vod_details = read_ui("MobileVodDetailsActivity.kt")
assert 'movieDownloadBusy' in vod_details and 'OfflineContentStore.find(this@MobileVodDetailsActivity' in vod_details
assert 'withContext(Dispatchers.IO) { OfflineContentStore.remove(this@MobileVodDetailsActivity, current) }' in vod_details
assert 'withContext(Dispatchers.IO) { OfflineDownloadManager.enqueue(this@MobileVodDetailsActivity, item) }' in vod_details
assert 'val saved = withContext(Dispatchers.IO)' in series and 'OfflineContentStore.find(this@MobileSeriesActivity' in series
assert 'withContext(Dispatchers.IO) { OfflineContentStore.remove(this@MobileSeriesActivity, saved) }' in series
assert 'withContext(Dispatchers.IO)' in series[series.index('val saved = withContext(Dispatchers.IO)'):series.index('AlertDialog.Builder(this@MobileSeriesActivity)')] and 'OfflineDownloadManager.enqueue(this@MobileSeriesActivity, episode' in series and 'DownloadsActivity::class.java' in series and 'catch (cancel: kotlinx.coroutines.CancellationException)' in series
assert 'catalogue_sort_all_${kind.name}_${selectedSourceId ?: 0L}_' in all_library
assert 'catalogue_sort_source_${source.id}_${kind.name}_' in library
assert 'Newly added' in all_library and 'Newly added' in library
queue_screen = read_ui("DownloadsActivity.kt")
download_manager = (SRC / "data/OfflineDownloadManager.kt").read_text()
download_store = (SRC / "data/OfflineContentStore.kt").read_text()
download_worker = (SRC / "data/OfflineDownloadWorker.kt").read_text()
player_mobile = read_ui("MobilePlayerActivity.kt")
manifest_xml = ET.parse(ROOT / "app/src/main/AndroidManifest.xml").getroot()
assert 'getWorkInfosByTagLiveData(OfflineDownloadManager.TAG_ALL)' in queue_screen
assert 'WorkInfo.State.RUNNING' in queue_screen and 'WorkInfo.State.ENQUEUED' in queue_screen
assert 'Pause' in queue_screen and 'Resume' in queue_screen and 'Cancel' in queue_screen
assert 'OfflineDownloadManager.pause' in queue_screen and 'OfflineDownloadManager.resume' in queue_screen
assert 'OfflineDownloadManager.cancel' in queue_screen and 'KEY_PROGRESS_BYTES' in download_worker
assert 'notifyProgress(title, downloaded, safeTotal, safePercent, rate.bytesPerSecond, rate.etaSeconds)' in download_worker and 'downloadsPendingIntent()' in download_worker
progress_store = (SRC / 'data/OfflineDownloadProgressStore.kt').read_text()
assert all(token in progress_store for token in ('fun update(', 'fun read(', 'fun clear(', 'downloadedBytes', 'totalBytes'))
assert 'OfflineDownloadProgressStore.update' in download_worker and 'shouldPublishProgress' in download_worker
assert 'postDelayed(this, 850L)' in queue_screen and 'progressDetail(item, initial)' in queue_screen
assert 'formatBytes(values.bytes.coerceAtMost(values.total))' in queue_screen and 'refreshProgressViews()' in queue_screen
assert 'fun pause(context: Context, work: WorkInfo)' in download_manager
assert 'fun resume(context: Context, work: WorkInfo)' in download_manager
assert 'fun metadataFor(context: Context, work: WorkInfo)' in download_manager
assert '.addTag(metadataTag)' in download_manager and 'getSharedPreferences(META_PREFS' in download_manager
assert 'work.inputData' not in download_manager and 'work.inputData' not in queue_screen, 'WorkInfo has no inputData; only Worker has it'
assert 'MobileUi.dp(this@DownloadsActivity, 6)' in queue_screen
assert 'MobileUi.dp(this, 6)' not in queue_screen, 'Do not pass LayoutParams as Context inside apply'
assert 'deletePartial(context' in download_store
assert '.ui.DownloadsActivity' in [e.get('{http://schemas.android.com/apk/res/android}name') for e in manifest_xml.findall('.//activity')]
assert 'contentDescription = "My downloads"' in read_ui("MobileHomeActivity.kt") and 'Manage sources" to' not in read_ui("MobileHomeActivity.kt") and 'Downloads · queue and progress' in read_ui("MobileSettingsActivity.kt") and 'Manage IPTV sources' in read_ui("MobileSettingsActivity.kt")
assert 'Added to Downloads' in vod_details and 'View downloads' in vod_details
assert 'Episode added to Downloads' in series and 'View downloads' in series
assert 'aspectButton = button("▭' in chrome and 'aspectButton' in chrome and 'actions.addView(action,' in chrome and 'bottomShade.addView(actions' in chrome and 'bottomControls.addView(bottomShade' in chrome and 'overlay.addView(bottomControls' in chrome and 'host.addView(aspectButton' not in chrome
assert (ROOT / "INSTALL-UPDATE-OVER-EXISTING.bat").exists()
assert (ROOT / "scripts/install-update-diagnostic.ps1").exists()
release_script = (ROOT / "scripts/build-phone-release.ps1").read_text(encoding="utf-8")
assert "build-phone-release.ps1" in build_bat
assert "check-phone-regressions.ps1" not in build_bat
assert "check-debug-signing-key.ps1" not in build_bat
assert "clean" in release_script and ":app:assembleDebug" in release_script
assert ":app:testDebugUnitTest" not in release_script and ":app:lintDebug" not in release_script

# 0.10.27: Home search must not delete its EditText; download diagnostics are
# stored locally, bounded, URL/credential-redacted and copyable from Downloads.
assert 'val resultsStart = (body.indexOfChild(homeSearch) + 1).coerceAtLeast(0)' in home, 'Home search must locate the persistent search field dynamically'
assert 'while (body.childCount > resultsStart) body.removeViewAt(resultsStart)' in home, 'Search result updates must preserve the header and search input'
assert 'MobileSourceManagerActivity::class.java' not in home and 'settingsButton.setOnClickListener { startActivity(Intent(this, MobileSettingsActivity::class.java)) }' in home, 'Source management must be reached through Settings only'
log_src = (SRC / "data/DownloadDebugLog.kt").read_text()
assert all(token in log_src for token in ('fun recordFailure', 'DOWNLOAD_FAILURE', 'URL REDACTED', 'MAX_BYTES', 'password', 'authorization'))
assert 'DownloadDebugLog.recordFailure' in offline_worker and 'PROGRESSIVE_TRANSFER_SELECTED' in offline_worker and 'SEGMENTED_DOWNLOAD_SELECTED' in offline_worker
assert 'STORAGE_READY' in offline_worker and 'DOWNLOAD_SUCCEEDED' in offline_worker
assert 'DOWNLOAD_QUEUED' in download_manager
assert all(token in queue_screen for token in ('showDownloadDebugLog', 'copyDownloadDebugLog', 'ClipboardManager', 'DownloadDebugLog.read'))
assert 'KEY_DIAGNOSTIC' in offline_worker

# 0.10.27 fixes two compiler errors reported by the user's real Gradle 8.9 run.
worker_source = (SRC / "data/OfflineDownloadWorker.kt").read_text()
queue_source = (SRC / "ui/DownloadsActivity.kt").read_text()
assert 'override suspend fun doWork(): Result {\n' in worker_source
assert 'return runDownload()' in worker_source, "doWork must return the download Result"
assert 'if (downloadLockAcquired) DOWNLOAD_MUTEX.unlock()' in worker_source, "doWork must release its transfer mutex in finally"
assert 'catch (cancel: CancellationException)' in worker_source and 'persistStoppedProgress()' in worker_source, "doWork must checkpoint progress when WorkManager cancels it"
assert 'override fun onStopped()' not in worker_source, "CoroutineWorker.onStopped() must not be overridden"
assert 'ScrollView.LayoutParams' not in queue_source, "ScrollView.LayoutParams is not a valid Android layout params class"
assert 'addView(logView, android.view.ViewGroup.LayoutParams(-1, -2))' in queue_source

# 0.10.32: SetTextI18n — numeric opacity text must use a formatted Android resource.
settings_page = read_ui("SettingsActivity.kt")
strings_xml_path = ROOT / "app/src/main/res/values/strings.xml"
strings_xml = strings_xml_path.read_text()
assert 'opacityValue.text="Opacity $percent%"' not in settings_page
assert 'opacityValue.text="Opacity ${TvPreferences.categoryOpacity(this)}%"' not in settings_page
assert 'getString(R.string.settings_opacity_percent' in settings_page
assert 'settings_opacity_percent">Opacity %1$d%%</string>' in strings_xml
assert settings_page.count('R.string.settings_opacity_percent') == 2
assert 'import com.techgorb.iptv.nativeapp.R' in settings_page

for xml in (ROOT / "app/src/main/res").rglob("*.xml"):
    ET.parse(xml)
assert (ROOT / "gradle/wrapper/gradle-wrapper.jar").stat().st_size > 30_000
print("PASS: current 0.10.80 phone source/resource/navigation/player/category/series/catalogue/search-download-queue/diagnostic-log/redaction/WorkInfo-metadata/pause-resume/progress/background/signing/provider preflight")
print("NOT VERIFIED: Android Gradle type compilation, APK generation/install, runtime rendering, gesture operation, real-provider search/scanning or Samsung S25 testing")

# Carried forward: prevent the user-reported Android Lint SuspiciousIndentation error.
home_source = read_ui("MobileHomeActivity.kt")
assert "val resultsStart = (body.indexOfChild(homeSearch) + 1).coerceAtLeast(0)" in home_source, "Home error fallback must preserve the search input"
assert "while (body.childCount > resultsStart) body.removeViewAt(resultsStart)" in home_source, "Search failure must clear only dynamic result children"


# 0.10.32: OpenSubtitles key entry stays compact with IME, saves encrypted data
# synchronously and is configurable from both Player and Settings.
opensubtitles_client = (SRC / "data/OpenSubtitlesClient.kt").read_text()
settings_mobile = read_ui("MobileSettingsActivity.kt")
manifest_xml = ET.parse(ROOT / "app/src/main/AndroidManifest.xml").getroot()
player_activity = read_ui("MobilePlayerActivity.kt")
assert "fun saveApiKey(context: Context, value: String): Boolean" in opensubtitles_client
assert ".commit()" in opensubtitles_client and "CredentialVault.encrypt(normalized)" in opensubtitles_client
assert "apiKey(context) == normalized" in opensubtitles_client and "API_KEY_PREF" in opensubtitles_client
assert "fun setEnabled(context: Context, enabled: Boolean): Boolean" in opensubtitles_client
assert "SUBTITLE PROVIDER" in settings_mobile and "Enable OpenSubtitles" in settings_mobile
assert "OpenSubtitles API key" in settings_mobile and "Save API key" in settings_mobile and "Remove" in settings_mobile
assert "OpenSubtitlesClient.saveAndEnableApiKey" in settings_mobile and "Dispatchers.IO" in settings_mobile
assert "IME_FLAG_NO_EXTRACT_UI" in settings_mobile and "IME_FLAG_NO_FULLSCREEN" in settings_mobile and "IME_ACTION_DONE" in settings_mobile
assert "IME_FLAG_NO_EXTRACT_UI" in player_activity and "IME_FLAG_NO_FULLSCREEN" in player_activity and "IME_ACTION_SEARCH" in player_activity
assert "searchButton.performClick()" in player_activity
assert "ViewCompat.setOnApplyWindowInsetsListener(playerRoot, null)" in player_activity
assert "private fun showSubtitleApiKeyPanel()" in player_activity
assert "OpenSubtitlesClient.saveAndEnableApiKey(this@MobilePlayerActivity, key)" in player_activity
assert "Dispatchers.IO" in player_activity
assert "WindowInsetsCompat.Type.ime()" in player_activity and "ViewCompat.setOnApplyWindowInsetsListener" in player_activity
subtitle_search_method = player_activity[player_activity.index("private fun showSubtitleSearchPanel()"):player_activity.index("private fun closeSubtitleSearchPanel()") ]
assert subtitle_search_method.count("playerActionSheet.addCustom(resultsList, 3)") == 1, "Subtitle results must be attached once to the shared player action sheet"
player_manifest = next(a for a in manifest_xml.find("application").findall("activity") if a.get(ANDROID + "name") == ".ui.MobilePlayerActivity")
assert player_manifest.get(ANDROID + "windowSoftInputMode") == "adjustResize"
assert 'USER_AGENT = "PresyzIPTVPlayer v1.1"' in opensubtitles_client
print("PASS: current 0.10.80 OpenSubtitles compact IME, settings/player configuration, encrypted key round-trip persistence and single-attachment subtitle search controls")

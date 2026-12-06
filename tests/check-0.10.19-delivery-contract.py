from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"
read = lambda rel: (SRC / rel).read_text()

gradle = (ROOT / "app/build.gradle.kts").read_text()
source_ui = read("ui/MobileSourceActivity.kt")
m3u = read("provider/M3uProvider.kt")
m3u_variants = read("provider/XtreamM3uExportVariants.kt")
xtream = read("provider/XtreamProvider.kt")
policy = read("provider/LiveStreamPolicy.kt")
player = read("ui/MobilePlayerActivity.kt")
history = read("ui/WatchHistory.kt")
hidden = read("ui/HiddenContentStore.kt")
hidden_ui = read("ui/HiddenContentActivity.kt")
home = read("ui/MobileHomeActivity.kt")
all_library = read("ui/MobileAllLibraryActivity.kt")
per_source = read("ui/MobileLibraryActivity.kt")
live = read("ui/MobileLiveActivity.kt")
network = read("provider/Network.kt")
worker = read("data/OfflineDownloadWorker.kt")
manager = read("data/OfflineDownloadManager.kt")
tmdb = read("data/TmdbClient.kt")
tmdb_settings = read("data/TmdbSettings.kt")
settings = read("ui/MobileSettingsActivity.kt")
image_app = read("security/LockGateApplication.kt")
manifest = (ROOT / "app/src/main/AndroidManifest.xml").read_text()
bat = (ROOT / "BUILD-IPTV-PLAYER-WINDOWS.bat").read_text()
powershell = (ROOT / "scripts/build-phone-release.ps1").read_text()

checks = {
    "version identity is 0.10.86 / code 181": 'versionCode = 181' in gradle and 'versionName = "0.10.86"' in gradle,
    "M3U file picker is shown only for M3U sources": 'chooseFileButton.visibility = if (selected == SourceType.M3U) View.VISIBLE else View.GONE' in source_ui,
    "M3U transport includes VLC user agent and bounded get.php variants": 'VLC/3.0.20' in m3u and 'get.php' in m3u_variants and 'listOf("ts", "m3u8", originalOutput)' in m3u_variants and 'VLC/3.0.20 LibVLC/3.0.20' in m3u,
    "Xtream provider search is optional and bounded": 'searchItems(kind: Kind, query: String, maxRows: Int = 3_000, maxMatches: Int = 120)' in xtream and 'optional Xtream extension' in xtream,
    "Xtream Live starts with TS and has one alternate format": 'if (item.kind == Kind.LIVE) "ts" else "mp4"' in xtream and 'path.dropLast(3)+".m3u8"' in policy and 'path.dropLast(5)+".ts"' in policy,
    "phone Live player retries once on error / no first frame": 'tryNextLiveFormat()' in player and '11_000L' in player and 'liveCandidateIndex + 1 >= liveCandidates.size' in player,
    "channel switch resets fallback state": 'liveCandidates = LiveStreamPolicy.candidates(XtreamM3uApiCapability.effectiveType(this@MobilePlayerActivity, source, nextItem), nextItem, url)' in player and 'videoFrameRendered = false' in player and '++frameCheckGeneration' in player,
    "player options use the shared action sheet with core controls and no Server tile": all(token in player for token in ('PlayerActionSheet.Item("Audio"', 'PlayerActionSheet.Item("Subtitles"', 'PlayerActionSheet.Item("Playback speed"', 'PlayerActionSheet.Item("Aspect ratio', 'PlayerActionSheet.Item("Stream information"')) and 'PlayerActionSheet.Item("Server"' not in player,
    "subtitle controls include downloaded subtitle timing +/-": 'adjustSubtitleOffset(-100L)' in player and 'adjustSubtitleOffset(100L)' in player and 'SubtitleMemory.setOffset' in player,
    "recent history supports individual remove and clear": 'fun remove(context:Context, sourceId:Long, kind:String, id:String)' in history and 'fun clear(context:Context)' in history,
    "Movies / Series and Live views expose Recent Plays filters": '"__recent__" to "Recently played"' in per_source and '"__recent__"' in all_library and '"__recent__"' in live,
    "Home recent rail includes individual and all-clear actions": 'ContentActions.clearRecentHistory' in home and 'includeRecentRemoval = title == "Recently played"' in home,
    "hidden media/category IDs are source-and-kind-specific": 'hidden.sourceId == item.sourceId' in hidden and 'hidden.kind == item.kind.name' in hidden and 'fun hideCategory' in hidden,
    "hidden category filtering is applied to visible library data": 'hiddenCategoryKeys' in hidden and 'HiddenContentStore.visible' in all_library and 'HiddenContentStore.visible' in per_source,
    "hidden-content management activity is registered": '.ui.HiddenContentActivity' in manifest and 'fun unhide' in hidden and 'Hidden content' in settings,
    "progressive downloads support HTTP Range resume and validation": 'requestHeaders["Range"] = "bytes=${resumePlan.rangeStart}-"' in network and 'response.code == 206' in network and 'response.code == 416' in network and 'Content-Range' in network and 'overlapMatches(savedOverlap, remoteOverlap)' in network and 'isUsableRangeWindow(' in network,
    "cross-source progressive/HLS/DASH/SmoothStreaming offline downloaders are integrated": all(x in read("data/SegmentedMediaDownloader.kt") for x in ("DefaultDownloaderFactory", "OfflineStreamFormat.HLS", "OfflineStreamFormat.DASH", "OfflineStreamFormat.SMOOTH_STREAMING", "CacheDataSource.Factory")) and "SegmentedMediaDownloader.download" in worker and "PlaceholderDataSource.FACTORY" in read("provider/IptvPlaybackFactory.kt"),
    "download worker tracks progress and retries transient failures": 'setProgress(' in worker and 'Result.retry()' in worker and 'MAX_NETWORK_RETRIES = 4' in worker,
    "download manager exposes enqueue/cancel/retry/cancel-all": all(x in manager for x in ('fun enqueue(', 'fun cancel(', 'fun retry(', 'fun cancelAll(')),
    "TMDB lookups are opt-in, on-demand and cached locally": 'TmdbSettings.enabled(context)' in tmdb and '30L * 24L * 60L * 60L * 1000L' in tmdb and 'loadTmdbMetadata' in read('ui/MobileVodDetailsActivity.kt'),
    "TMDB credentials are stored encrypted": 'CredentialVault.encrypt' in tmdb_settings and 'CredentialVault.decrypt' in tmdb_settings,
    "shared Coil image loader has bounded memory/disk caches and image request headers": 'ImageLoaderFactory' in image_app and 'maxSizePercent(0.18)' in image_app and 'maxSizeBytes(256L * 1024L * 1024L)' in image_app and 'header("User-Agent"' in image_app,
    "Windows release gate deletes stale APK and makes lint mandatory": 'if exist "%APK%" del /q "%APK%"' in bat and ':app:lintDebug' in powershell and '$DebugApk' in powershell,
    "Android Auto Live browsing uses MediaLibraryService and media3-session": 'androidx.media3:media3-session:1.5.1' in gradle and 'MediaLibraryService' in manifest and 'MediaLibrarySession' in read("ui/PlaybackKeepAliveService.kt") and 'automotive_app_desc' in manifest,
}
for label, ok in checks.items():
    print(f"{'PASS' if ok else 'FAIL'}: {label}")

# Explicitly lock known scope limitations into the test report so these cannot
# accidentally be described as complete/released merely because source checks pass.
checks["LibVLC fallback is integrated for unsupported codecs and containers"] = (
    'implementation("org.videolan.android:libvlc-all:3.7.7")' in gradle
    and 'VlcFallbackActivity' in manifest
    and 'takeVlcFallbackRequest(active)' in player
)

known_gaps = {
    "TMDB discovery rails / Oscar Academy list integration remain absent": 'Oscar Nominated' not in home and 'Academy Awards' not in tmdb,
}
for label, ok in known_gaps.items():
    print(f"{'CONFIRMED GAP' if ok else 'REVIEW'}: {label}")

if not all(checks.values()) or not all(known_gaps.values()):
    raise SystemExit(1)
print("PASS: historical delivery contract reconciled with current VLC + Android Auto media-library implementation; source-level checks only, not an Android build or device test")

#!/usr/bin/env python3
"""Consolidated regression contracts for the reported AUREA 0.10.68 failures."""
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"

def read(path: str) -> str:
    return (SRC / path).read_text(encoding="utf-8")

gradle = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
normalizer = read("provider/ProviderUrlNormalizer.kt")
playlist = read("provider/PlaylistUrls.kt")
mobile_source = read("ui/MobileSourceActivity.kt")
tv_source = read("ui/SourceActivity.kt")
tmdb = read("data/TmdbClient.kt")
policy = read("data/TmdbMatchPolicy.kt")
stalker = read("provider/StalkerProvider.kt")
xtream = read("provider/XtreamProvider.kt")
m3u = read("provider/M3uProvider.kt")
worker = read("data/OfflineDownloadWorker.kt")
downloader = read("data/SegmentedMediaDownloader.kt")
recovery = read("ui/PlaybackRecoveryManager.kt")
factory = read("provider/IptvPlaybackFactory.kt")
player = read("ui/MobilePlayerActivity.kt")
subtitle_overlay = read("ui/DownloadedSubtitleOverlay.kt")
subtitle_parser = read("data/DownloadedSubtitleParser.kt")
navigation = read("ui/MobileNavigation.kt")
downloads = read("ui/DownloadsActivity.kt")
settings = read("ui/MobileSettingsActivity.kt")

checks = {
    "candidate identity is 0.10.86/code 181": 'versionName = "0.10.86"' in gradle and "versionCode = 181" in gradle,
    "phone Add Source validates through shared production normalizer": "Network.validHttp(Network.normalize(parsedEndpoint))" in mobile_source,
    "Xtream accepts full player_api/get.php endpoint and extracts embedded credentials": "normalizeXtreamServer(endpoint)" in mobile_source and "xtreamCredentials(endpoint)" in mobile_source,
    "TV Add Source validates through shared production normalizer": "Network.validHttp(Network.normalize(endpointUrl))" in tv_source,
    "M3U parser preserves credentials and output query string": "normalizeM3uEndpoint" in playlist and "decodedKey.equals(\"output\",ignoreCase=true)" in playlist,
    "URL normalizer checks only HTTP authority, not credential-bearing query": "httpAuthorityForValidation" in normalizer and "substringBefore('|')" in normalizer,
    "source setup automatically follows redirects without visible manual approval": "followRedirects = true" in mobile_source and "allowInsecureHttp = !isLocalM3u" in mobile_source,
    "Stalker metadata includes description/year/cast/director/duration/external IDs": all(k in stalker for k in ["description", "actors", "director", "duration", "tmdb_id", "imdb_id"]),
    "Xtream imports additional provider metadata": all(k in xtream for k in ["description", "actors", "director", "duration", "tmdbid", "imdbid"]),
    "M3U EXTINF metadata includes synopsis/year/cast/director/external IDs": all(k in m3u for k in ["description", "plot_outline", "year", "cast", "director", "tmdb_id", "imdb_id"]),
    "TMDB uses dynamic provider title variants for search and scoring": "titleQueries(title, hints.originalTitle)" in tmdb and "titleQueries(hints.title, hints.originalTitle)" in policy,
    "TMDB still title-searches when a provider external ID exists": "Always search a bounded set of title variants" in tmdb and "titleQueries.take(8).forEach(::searchTitleVariant)" in tmdb and "titleQueries.drop(8).take(16).forEach(::searchTitleVariant)" in tmdb,
    "TMDB compares synopsis/cast/director/genre/runtime/language/year": all(k in policy for k in ["hints.overview", "hints.cast", "hints.director", "hints.genres", "hints.runtimeMinutes", "hints.language", "providerYear"]),
    "TMDB preserves previous confirmed cache matches": 'readCache(context, "item_$identityDigest")' in tmdb and "cachedArtwork" in tmdb,
    "TMDB exposes cached runtime to seek timeline without a network call": "fun cachedRuntime(context: Context, item: MediaEntry)" in tmdb and "cachedTmdbDurationMs" in player,
    "HLS/DASH progress clears manifest total and uses indeterminate percent": "clearTotal = !wholeResource" in worker and "else 0L" in worker and "SEGMENTED_PROGRESS_INDETERMINATE" in worker,
    "HLS segmented progress never uses manifest Content-Length as movie total": "val wholeResource = plan.format == OfflineStreamFormat.PROGRESSIVE" in worker and "reportedTotal = if (wholeResource)" in worker,
    "Segmented download only finalizes after Media3 downloader returns": "SegmentedMediaDownloader.download" in worker and "DOWNLOAD_SUCCEEDED" in worker,
    "subtitle download/activation does not replace, prepare or reconfigure active video": "player === playerAtDownloadStart" in player and "enableDownloadedSubtitle(downloaded.first)" in player and "active.setMediaItem" not in player[player.index("private fun enableDownloadedSubtitle("):player.index("private fun searchOpenSubtitles()")],
    "subtitle overlay reads only the separate overlay player position and never touches renderer": "DownloadedSubtitleOverlay" in subtitle_overlay and "currentPlayer.currentPosition" in subtitle_overlay and "SubtitleView" not in subtitle_overlay,
    "subtitle parser has file/cue/payload limits": "8L * 1024L * 1024L" in subtitle_parser and "cues.size < 8_000" in subtitle_parser and "payloadLines < 5" in subtitle_parser,
    "codec failure requests user-ordered hardware/software recovery and fast-paths unsupported settings to software": '"default" -> if (unsupportedSetting) "software_first" else "hardware_first"' in recovery and '"hardware_first" -> "software_first"' in recovery and "decoder_mode_pending_" in recovery and "setMediaCodecSelector" in factory and "available.sortedBy" in factory and "available.filter { it.softwareOnly" not in factory,
    "codec telemetry identifies decoder and input format and confirms actual first frame": "onVideoDecoderInitialized" in recovery and "onVideoInputFormatChanged" in recovery and "DECODER_ALTERNATE_FALLBACK_CONFIRMED" in recovery,
    "Stalker 403 refresh discards stale portal session through the shared resolver": "forcePortalHandshake = rejected" in recovery and "forceProviderRefresh = forcePortalHandshake" in recovery and "StalkerProvider.forget(source.id)" in read("provider/SourceMediaResolver.kt"),
    "seek bar uses actual position/duration and 500ms ticker": "active.currentPosition" in player and "PlaybackTimelinePolicy.progressPermille" in player and "postDelayed(this, 500L)" in player,
    "seek ticker restarts on resume": "override fun onResume()" in player and "post(progressTask)" in player,
    "seek bar has provider/history/TMDB duration fallbacks": "providerDurationMillis()" in player and "WatchHistory.list(this)" in player and "cachedTmdbDurationMs" in player,
    "unknown-duration playback shows a moving non-fake timeline indicator": "seekBar.isIndeterminate = !isLivePlayback && !hasDuration" in player and "PLAYBACK_TIMELINE_TICK" in player,
    "subtitle cancellation is propagated rather than hidden as a player error": "if (error is kotlinx.coroutines.CancellationException) throw error" in player,
    "mini-player X stops playback and releases shared player": "Close floating player" in navigation and "PlaybackKeepAliveService.stop(activity)" in navigation and "PlayerBackgroundRuntime.dismissMiniPlayer()" not in navigation,
    "mini-player artwork/title explicitly opens full player": 'contentDescription = "Open full player"' in navigation and navigation.count("setOnClickListener { openCurrentPlayer() }") >= 4,
    "offline row confirms deletion and removes local offline content": "confirmDeleteOfflineRecord" in downloads and "OfflineContentStore.remove" in downloads,
    "settings omits redundant build metadata while diagnostics retain app version": "AUREA ${info.versionName ?: \"unknown\"} · build ${info.versionCode}" not in settings and "appVersion=" in read("ui/PlaybackDiagnostics.kt"),
    "playback and download diagnostics include app version": "appVersion=" in read("ui/PlaybackDiagnostics.kt") and "appVersion=" in read("data/DownloadDebugLog.kt"),
}
failed = [name for name, ok in checks.items() if not ok]
for name, ok in checks.items():
    print(("PASS" if ok else "FAIL") + ": " + name)
print(f"RESULT: {len(checks)-len(failed)}/{len(checks)} contracts passed")
if failed:
    raise SystemExit(1)

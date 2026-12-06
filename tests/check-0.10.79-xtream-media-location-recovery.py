from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
def read(path): return (ROOT / path).read_text(encoding="utf-8")

app = read("app/build.gradle.kts")
policy = read("app/src/main/java/com/techgorb/iptv/nativeapp/provider/XtreamVodExtensionPolicy.kt")
provider = read("app/src/main/java/com/techgorb/iptv/nativeapp/provider/XtreamProvider.kt")
recovery = read("app/src/main/java/com/techgorb/iptv/nativeapp/ui/PlaybackRecoveryManager.kt")
worker = read("app/src/main/java/com/techgorb/iptv/nativeapp/data/OfflineDownloadWorker.kt")
background = read("app/src/main/java/com/techgorb/iptv/nativeapp/data/BackgroundPlaybackPreferences.kt")
settings = (ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileSettingsActivity.kt").read_text(encoding="utf-8")
player = (ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobilePlayerActivity.kt").read_text(encoding="utf-8")
checks = {
    "candidate package identity increments from 0.10.80": 'versionName = "0.10.86"' in app and "versionCode = 181" in app,
    "background preference defaults off without overriding previously saved choices": 'getBoolean("enabled_${kind.name.lowercase()}", false)' in background,
    "AUREA retains three independent Live, Movie and Series defaults plus category overrides": all(x in settings for x in ('addBackgroundSwitch(page, "Live TV · default"', 'addBackgroundSwitch(page, "Movies · default"', 'addBackgroundSwitch(page, "Series · default"', 'addBackgroundCategoryOverrides(page)')),
    "playback reads the exact source, media kind and provider category preference": 'BackgroundPlaybackPreferences.enabled(this@MobilePlayerActivity, source.id, kind, item.categoryId)' in player,
    "provider location holds stream ID separately from local MediaEntry identity": "data class XtreamMediaLocation(" in policy and "val serverBase: String = \"\"" in policy and "local catalogue identity" in policy,
    "provider stream ID validation rejects path separators and traversal": "it != \".\" && it != \"..\"" in policy and "[A-Za-z0-9_-]{1,128}" in policy,
    "movie details consume both stream_id and container_extension": 'movie?.opt("stream_id")' in provider and 'movie?.optString("container_extension")' in provider,
    "series detail resolves the matching episode ID and extension": 'episode.opt("id")?.toString() == episodeId' in provider and 'episode.optString("container_extension")' in provider,
    "normal movie route remains Xtream /movie route with encoded path segments": '"movie"' in provider and 'Network.encodePathSegment(streamId)' in provider and 'return "$mediaServer/$path/$userSegment/$passwordSegment/$idSegment.$ext"' in provider,
    "playback 404 refresh uses the authoritative location and retries only a changed URL": "refreshMediaLocation(state.item, forceServerRefresh = true)" in recovery and "playbackUrl(state.item, location)" in recovery and "freshUrl == state.url" in recovery,
    "playback recovery does not replace local item ID with transport ID": "val refreshed = state.item.copy(extension = location.extension)" in recovery and "state.item = refreshed" in recovery,
    "download 404 refresh uses the same authoritative location": "refreshMediaLocation(item, forceServerRefresh = true)" in worker and "playbackUrl(item, location)" in worker,
    "download persists only a changed Xtream extension and keeps the stable item UID": "val refreshed = item.copy(extension = refreshedLocation.extension)" in worker and "db.mediaById(sourceId, kind, itemUid)" in worker and "if (refreshedLocation != null && !refreshedLocation.extension.equals(item.extension, true))" in worker,
    "download retains the selected User-Agent and identity encoding after URL rebuild": "DownloadUserAgentPolicy.apply(requestHeaders, downloadProfile)" in worker and 'requestHeaders["Accept-Encoding"] = "identity"' in worker,
    "no arbitrary extension cycling is part of the recovery implementation": all(x not in recovery + worker for x in ("container_avi", "container_m4v", "container_mov", "container_ts")),
}
failed = [name for name, ok in checks.items() if not ok]
for name, ok in checks.items():
    print(("PASS" if ok else "FAIL") + ": " + name)
if failed:
    raise SystemExit(f"{len(failed)} Xtream/media/background checks failed: {failed}")
print(f"PASS: {len(checks)}/{len(checks)} Xtream media-location and GPTv50 category background contracts")

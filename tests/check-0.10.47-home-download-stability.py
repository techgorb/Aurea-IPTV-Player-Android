#!/usr/bin/env python3
"""Source-contract checks for 0.10.68 home, progress, and offline-library fixes."""
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"
def read(path): return (SRC / path).read_text(encoding="utf-8")

gradle=(ROOT/"app/build.gradle.kts").read_text(encoding="utf-8")
home=read("ui/MobileHomeActivity.kt")
manager=read("data/OfflineDownloadManager.kt")
worker=read("data/OfflineDownloadWorker.kt")
queue=read("ui/DownloadsActivity.kt")
store=read("data/OfflineContentStore.kt")
cache=read("data/OfflineMediaCache.kt")
downloader=read("data/SegmentedMediaDownloader.kt")
player=read("provider/IptvPlaybackFactory.kt")
playerUi=read("ui/MobilePlayerActivity.kt")
settings=read("ui/MobileSettingsActivity.kt")

checks={
  "release identity 0.10.86 / code 181": 'versionName = "0.10.86"' in gradle and 'versionCode = 181' in gradle,
  "continue watching is a poster rail": 'HorizontalScrollView(this)' in home and 'railTitle = "Continue watching"' in home and 'posterFrame.addView(poster' in home,
  "continue watching progress overlay is present": '"$watched% watched"' in home and 'progressTrack' in home,
  "populated home settings opens Settings, with no source-management shortcut": 'settingsButton.setOnClickListener { startActivity(Intent(this, MobileSettingsActivity::class.java)) }' in home and 'MobileSourceManagerActivity' not in home,
  "first-run onboarding still offers Add your first source": 'Add your first source' in home,
  "source administration remains available in Settings": 'Manage IPTV sources' in settings or 'Manage sources' in settings,
  "home favorites use shared horizontal catalogue rails": 'addContentRail("Favourites", favorites)' in home,
  "Continue Watching renders before catalogue rails": home.index('renderContinueWatching(sourceIds)') < home.index('addContentRail("Recently added movies"'),
  "queue metadata is committed before WorkManager enqueue": 'putString(tag, json.toString()).commit()' in manager and 'check(committed)' in manager,
  "downloads UI reads engine-specific progress without combining stale engines": '"media3_cache" -> saved?.downloadedBytes ?: workBytes' in queue and '"range_file" -> if (partial > 0L)' in queue,
  "downloads UI refreshes progress in place": 'postDelayed(this, 850L)' in queue and 'refreshProgressViews()' in queue,
  "downloads UI displays downloaded bytes, total and percent": 'of ${formatBytes(values.total)} downloaded' in queue and '${values.percent}%' in queue,
  "media3 cache-progress state is persisted": 'engine = "media3_cache"' in worker and 'OfflineDownloadProgressStore.update' in worker,
  "fallback state is synchronously persisted before Media3 transfer": 'stage = "progressive_media3_fallback", synchronous = true' in worker,
  "direct Range preflight reserves full size if Range is ignored": 'else probe.contentLength' in worker,
  "Media3 fallback reserves additional cache bytes": 'OfflineStorageBudget.checkBeforeStart(applicationContext,' in worker and 'probe.contentLength - cacheBytesBeforeFallback' in worker,
  "progressive downloader and player use the same custom cache key": '.setCustomCacheKey(cacheId)' in downloader and 'setCustomCacheKey(customCacheKey)' in player and 'offlineRecord.cacheKeyMode == "custom"' in playerUi,
  "cache key mode persists in offline index": 'put("cacheKeyMode", record.cacheKeyMode)' in store and 'optString("cacheKeyMode")' in store,
  "legacy progressive cache records infer the custom key mode": 'o.optString("extension").equals("media", true)' in store and 'startsWith("video/", true)' in store,
  "truncated progressive Media3 responses cannot be marked complete": 'bytesAfter < plan.probe.contentLength' in downloader and 'has not been marked complete' in downloader,
  "offline cache is in app-private files, not evictable cache directory": 'File(app.filesDir, CACHE_DIRECTORY)' in cache and 'NoOpCacheEvictor()' in cache,
  "offline index primary and backup use synchronous commits": 'putString(KEY, nextJson).commit()' in store and 'putString(BACKUP_KEY, previousJson).commit()' in store,
}
failed=[]
for label,ok in checks.items():
 print(("PASS" if ok else "FAIL")+": "+label)
 if not ok: failed.append(label)
if failed: raise SystemExit(f"{len(failed)} home/download stability checks failed")
print(f"PASS: {len(checks)} home/download stability contracts")

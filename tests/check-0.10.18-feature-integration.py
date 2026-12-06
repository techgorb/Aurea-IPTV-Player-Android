from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"
def read(rel): return (SRC / rel).read_text()
home=read("ui/MobileHomeActivity.kt")
alllib=read("ui/MobileAllLibraryActivity.kt")
library=read("ui/MobileLibraryActivity.kt")
live=read("ui/MobileLiveActivity.kt")
series=read("ui/MobileSeriesActivity.kt")
details=read("ui/MobileVodDetailsActivity.kt")
manager=read("ui/MobileSourceManagerActivity.kt")
settings=read("ui/MobileSettingsActivity.kt")
player=read("ui/MobilePlayerActivity.kt")
source_select=read("ui/SourceSelection.kt")
m3u=read("provider/M3uProvider.kt")
stalker=read("provider/StalkerProvider.kt")
stalker_query=read("provider/StalkerVodQuery.kt")
offline=read("data/OfflineContentStore.kt")
download=read("data/OfflineDownloadWorker.kt")
manager_download=read("data/OfflineDownloadManager.kt")
backup=read("data/FullBackupManager.kt")
manifest=(ROOT/"app/src/main/AndroidManifest.xml").read_text()
gradle=(ROOT/"app/build.gradle.kts").read_text()

# Disabled online sources are excluded at search/browse entry points and active screens close.
assert "SourceSelection.enabled(this, allSources)" in home
assert "SourceSelection.enabled(this, db.sources())" in home
assert "SourceSelection.enabled(this, db.sources())" in alllib
assert "!SourceSelection.isEnabled(this, source.id)" in library
assert "availableSources = SourceSelection.enabled(this, db.sources())" in live and "val refreshed = SourceSelection.enabled(this, db.sources())" in live
assert "!offlineOnly && ::source.isInitialized && !SourceSelection.isEnabled(this, source.id)" in series
assert "!SourceSelection.isEnabled(this, item.sourceId) && !movieOfflineSaved" in details
assert "SourceRefreshWorker.remove(this@MobileSourceManagerActivity, source.id)" in manager
assert "visibleIds(enabled,chosen)" in source_select

# Home search groups results and only creates rails for categories with items.
assert "searchHome(term)" in home
assert 'addContentRail("Movies · ${movies.size}", movies)' in home
assert 'addContentRail("Series · ${series.size}", series)' in home
assert 'addContentRail("Channels · ${channels.size}", channels)' in home
assert "if (visibleEntries.isEmpty()) return" in home
assert "renderRecentlyPlayed(sourceIds)" in home and "renderOfflineContent(sourceIds)" in home

# M3U scanning supports standard classification metadata and common episode naming.
assert 'attrs["tvg-type"]' in m3u
assert 'group-title' in m3u and 'videoFiles' in m3u
assert 'S(' in m3u and 'season' in m3u and 'episode' in m3u
assert "M3uProvider.import(source, emitBatch)" in read("data/CatalogRepository.kt")

# Stalker search tests alternative portal request dialects and wildcard category routes.
assert all(x in stalker for x in ('search-dual','search-wildcard','StalkerVodQuery.searchDual'))
assert '"category" to category' in stalker_query and '"genre" to category' in stalker_query
assert 'searchStalkerVodPage(source, token, "vod", page, "0")' in home and 'Kind.MOVIE -> movieRows' in home and 'Kind.SERIES -> seriesRows' in home

# Player uses immersive mode and retries system-bar hiding when it regains focus.
assert "View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY" in player
assert "WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars()" in player
assert "override fun onWindowFocusChanged(hasFocus: Boolean)" in player

# Per-category background play switches and media-playback foreground service.
for token in ('Kind.LIVE','Kind.MOVIE','Kind.SERIES','BackgroundPlaybackPreferences.setEnabled'):
    assert token in settings
assert 'PlayerBackgroundRuntime.keep' in player and 'PlaybackKeepAliveService.start' in player
assert '.ui.PlaybackKeepAliveService' in manifest and 'FOREGROUND_SERVICE_MEDIA_PLAYBACK' in manifest

# Device-local offline store spans source IDs and groups series episodes into one tile.
assert 'fun libraryEntries(context: Context, kind: Kind, visibleSourceIds: List<Long>? = null)' in offline
assert 'groupBy { r -> "${r.sourceId}:${r.parentSeriesKey.ifBlank { r.parentSeriesTitle }}" }' in offline
assert 'OfflineContentStore.libraryEntries(this, Kind.MOVIE)' in home
assert 'OfflineContentStore.libraryEntries(this, Kind.SERIES)' in home
assert 'OfflineContentStore.libraryEntries(' in alllib
assert 'OfflineContentStore.find(this@MobilePlayerActivity, sourceId, kind, itemId)' in player
assert 'Network.downloadToFile' in download and 'HLS/DASH' in read("provider/Network.kt")
assert 'OfflineContentStore.remove(this@MobileSeriesActivity, saved)' in series
assert 'withContext(Dispatchers.IO) { OfflineDownloadManager.enqueue(this@MobileVodDetailsActivity, item) }' in details
assert '"native_tv_offline", "native_tv_background_playback"' in backup
assert '"downloads"' in backup

# Category dropdown order: Recent, Offline, All, then provider categories.
recent=alllib.index('entries.add(Triple(null, "__recent__", "Recently played"))')
offline_i=alllib.index('entries.add(Triple(null, "__offline__", "Offline content"))')
all_i=alllib.index('entries.add(Triple(null, null, "All"))')
provider_i=alllib.index('categoryOptions.filter', all_i)
assert recent < offline_i < all_i < provider_i
assert 'selectedSourceId = null' in alllib and 'loadCategoriesForSelectedSource()' in alllib
assert 'revisionPoll.run()' in alllib  # disabled-source changes apply immediately on resume

assert 'versionCode = 181' in gradle and 'versionName = "0.10.86"' in gradle
print('PASS: source filtering, M3U classification, Stalker search variants, grouped Home search, immersive player, background-play settings, offline downloads/grouping, category order and 0.10.68 versioning')
print('NOT VERIFIED: complete Android compile/lint/APK or Samsung S25 runtime rendering')

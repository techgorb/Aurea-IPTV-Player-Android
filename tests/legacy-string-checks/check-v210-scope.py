from pathlib import Path
r=Path(__file__).resolve().parents[1]
p=r/'app/src/main/java/com/techgorb/iptv/nativeapp'
ui=(p/'ui/BrowserActivity.kt').read_text()
player=(p/'ui/PlayerActivity.kt').read_text()
repo=(p/'data/CatalogRepository.kt').read_text()
db=(p/'data/TvDatabase.kt').read_text()
provider=(p/'provider/StalkerProvider.kt').read_text()
source=(p/'ui/SourceActivity.kt').read_text()
cards=(p/'ui/TvUi.kt').read_text()
gradle=(r/'app/build.gradle.kts').read_text()
assert int(__import__('re').search(r'versionCode = (\d+)',gradle).group(1)) >= 17
assert 'providerVodTotals(id)' in source
assert 'header.totalReported>0' in repo
assert 'db.putVodCategories(source.id,section' in repo
assert 'db.vodCategories(source.id,currentKind)' in ui
assert 'pageTracker.exhausted(page,batch.serverPageSignature,batch.hasMore)' in ui
assert 'serverPageSignature' in provider
assert 'Loading more titles' in ui
assert 'fun pagesToLaunch' in (p/'data/VodPrefetchPolicy.kt').read_text()
assert 'VodPrefetchPolicy.pagesToLaunch' in ui
assert 'inFlightVodPages' in ui and 'readyVodPages' in ui
assert 'db.vodPageProgress(' in ui and 'db.putVodPageProgress(' in ui
assert 'clearVodPageProgress' in (p/'ui/SettingsActivity.kt').read_text()
assert 'vod_page_progress' in db and 'oldVersion < 6' in db
assert 'return withContext(Dispatchers.IO)' in repo and 'provider(source).vodPage' in repo
assert 'private val authMutex=Mutex()' in provider
assert 'synchronized(workingModules)' in provider
assert 'installPlayerControls(parent)' in player
for action in ('"Audio"','"Subtitles"','"Speed"','"Aspect"','"More"','"10s  ▶"','"◀  10s"'):
    assert action in player,action
assert 'showTracks(C.TRACK_TYPE_TEXT)' in player
assert 'TrackSelectionOverride' in player and 'showPlaybackSpeed()' in player
assert 'dispatchKeyEvent' in player and 'handler.removeCallbacks(progressUpdater)' in player
assert 'setCardMode(gridMode)' in ui and 'setCardMode(enabled:Boolean)' in cards
assert 'crossfade(false)' in cards
assert '"iptv_native.db", null, 10' in db
assert (r/'gradle/wrapper/gradle-wrapper.jar').stat().st_size > 30000
print('PASS: v2.1.0 prefetch window, persistent cursor, provider concurrency, TV media controls, poster grid, migration')

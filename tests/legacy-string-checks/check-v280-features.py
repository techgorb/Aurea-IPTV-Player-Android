#!/usr/bin/env python3
"""Source-wiring assertions, NOT proof of Android compilation or device behaviour."""
from pathlib import Path
src=Path(__file__).resolve().parents[1]/'app/src/main/java/com/techgorb/iptv/nativeapp'
def read(path): return (src/path).read_text()
rails=read('ui/VodRailsAdapter.kt')
browse=read('ui/BrowserActivity.kt')
worker=read('data/SourceRefreshWorker.kt')
settings=read('ui/SettingsActivity.kt')
parent=read('ui/ParentalControls.kt')
home=read('ui/HomeActivity.kt')
player=read('ui/PlayerActivity.kt')
episodes=read('ui/SeriesEpisodesActivity.kt')
db=read('data/TvDatabase.kt')
checks={
'VOD horizontal paging': 'loadMore(holder,false)' in rails and 'loadPage(category,offset,pageSize,foreground)' in rails,
'VOD bounded memory': 'MAX_CACHED_CATEGORIES' in rails and 'complete.remove(eldest.key)' in rails,
'Stalker repeat guard': 'railPageTrackers.getOrPut(trackerKey){VodPageTracker()}' in browse,
'Provider category cache': 'db.putVodPageProgress(source.id,requestedKind,cat.id,page,finished)' in browse,
'Stale category isolation': 'vodSort.name' in browse and 'setCatalogScope' in browse,
'Per-source periodic refresh': 'enqueueUniquePeriodicWork' in worker and 'ExistingPeriodicWorkPolicy.UPDATE' in worker,
'Refresh source preferences': 'SourceRefreshWorker.schedule' in settings and 'SourceRefreshWorker.remove' in settings,
'Network and battery constraints': 'NetworkType.CONNECTED' in worker and 'setRequiresBatteryNotLow(true)' in worker,
'Salted parental PIN': 'PBEKeySpec' in parent and 'SecureRandom' in parent and 'MessageDigest.isEqual' in parent,
'Parental restriction choices': 'showRestrictedCategories' in settings and 'perPage=35' in settings,
'Parental browser gate': 'ParentalControls.requireUnlock' in browse,
'Parental player gate': 'ParentalControls.requireUnlock' in player,
'Parental episodes gate': 'ParentalControls.requireUnlock' in episodes,
'Locked channel preview': 'ParentalControls.needsUnlock' in browse,
'Watch checkpoints': 'handler.postDelayed(this,30_000L)' in player and 'persistWatchProgress()' in player,
'Exact ID resume lookup': 'fun mediaById(' in db and 'db.mediaById(' in home,
'Episode lookup cache': 'database.putMedia(episodes)' in episodes,
'Home refresh without full recreate': 'historyHost' in home and 'host.removeAllViews()' in home,
'Interactive EPG selection': 'HorizontalScrollView' in browse and 'showProgrammeDetails(programme)' in browse,
}
for title,ok in checks.items():
    if not ok: raise AssertionError(title)
print(f'PASS: {len(checks)} new feature wiring checks (static only)')

from pathlib import Path
root=Path(__file__).resolve().parents[1]
alllib=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileAllLibraryActivity.kt').read_text()
live=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileLiveActivity.kt').read_text()
series=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileSeriesActivity.kt').read_text()
player=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobilePlayerActivity.kt').read_text()
db=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/data/TvDatabase.kt').read_text()
checks={
 'Movies/Series categories use a top dropdown, not horizontal category chips':'showCategoryMenu()' in alllib and 'categoryButton' in alllib and 'categoryTabs' not in alllib,
 'Live TV categories use a top app-styled dropdown':'showLiveCategoryMenu()' in live and 'categoryButton' in live and 'AlertDialog.Builder(this)' in live and 'All sources' in live and 'categoriesBySource[provider.id]' in live and 'PopupMenu' not in live,
 'bottom navigation is anchored to the screen bottom in library':'FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM)' in alllib,
 'bottom navigation is anchored to the screen bottom in Live TV':'FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM)' in live,
 'season selector uses a compact popup menu instead of platform Spinner':'showSeasonMenu()' in series and 'Spinner' not in series and 'seasonButton' in series,
 'episode rows use spacious image-led virtualized rows':'val artwork:ImageView' in series and 'MobileUi.dp(activityContext,104),MobileUi.dp(activityContext,62)' in series and 'RecyclerView.Adapter<EpisodeAdapter.Holder>' in series,
 'player exposes one unified Subtitles entry in the shared player chrome':'button("CC"' in (root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/UnifiedPlayerChrome.kt').read_text() and 'showSubtitleMenu(' in player and 'PlayerActionSheet' in player and 'PopupMenu' not in player,
 'player links to secure OpenSubtitles key management':'showSubtitleApiKeyPanel()' in player and 'OpenSubtitlesClient.saveAndEnableApiKey(this@MobilePlayerActivity, key)' in player and 'Dispatchers.IO' in player,
 'search falls back from stale/empty FTS to LIKE matching':'if(indexed.isEmpty() && fts!=null) readRows(false)' in db,
 'search ignores category restriction so results span the selected library':'query?.isBlank()!=false' in db,
}
for name,ok in checks.items(): print(('PASS' if ok else 'FAIL')+': '+name)
if not all(checks.values()): raise SystemExit(1)
print(f'{sum(checks.values())}/{len(checks)} passed')

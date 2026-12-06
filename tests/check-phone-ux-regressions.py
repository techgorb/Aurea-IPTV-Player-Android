from pathlib import Path
root=Path(__file__).resolve().parents[1]
settings=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileSettingsActivity.kt').read_text()
lib=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileLibraryActivity.kt').read_text()
all_lib=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileAllLibraryActivity.kt').read_text()
home=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileHomeActivity.kt').read_text()
tmdb=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/data/TmdbSettings.kt').read_text()
assert 'Enable TMDB metadata lookups' in settings and 'TMDB API key' in settings
assert 'TMDB-only titles are never added to playback lists' in settings
assert 'TmdbSettings.saveApiKey' in settings and 'lookup(this@MobileVodDetailsActivity' in (root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileVodDetailsActivity.kt').read_text()
assert 'CredentialVault.encrypt' in tmdb
assert 'Search all provider content' not in lib and 'searchEntireSource' not in lib
assert 'Search provider catalogue' not in all_lib and 'db.mediaFromSources' in all_lib
assert 'mediaFromSources(' in lib and 'categoryId = selectedCategory' in lib
assert 'screenWidthDp >= 900' in lib and 'screenWidthDp >= 700' in lib
assert 'FrameLayout.LayoutParams(MobileUi.dp(this@MobileLibraryActivity, 34)' in lib
assert 'FrameLayout.LayoutParams(MobileUi.dp(this@MobileAllLibraryActivity, 34)' in all_lib
assert 'FrameLayout.LayoutParams(MobileUi.dp(this, 34)' not in lib
assert 'FrameLayout.LayoutParams(MobileUi.dp(this, 34)' not in all_lib
assert 'VodSort.RECENTLY_LOADED' in home and 'RECENTLY ADDED' in home
assert 'homeRailScrollPositions[title] = scrollX' in home and 'rail.scrollTo(homeRailScrollPositions[title] ?: 0, 0)' in home
assert 'chooseSourceAndOpen' not in home
assert 'revisionPoll' in lib and 'stalker_index_complete_' in lib
for p in (root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui').glob('Mobile*Activity.kt'):
    if p.name != 'MobilePlayerActivity.kt':
        assert 'SCREEN_ORIENTATION_PORTRAIT' not in p.read_text(), p.name
print('PASS: TMDB encrypted opt-in settings, automatic local search, adaptive library layout, touch targets and catalogue-completion refresh')

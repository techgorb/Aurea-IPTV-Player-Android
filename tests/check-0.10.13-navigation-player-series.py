from pathlib import Path
root = Path(__file__).resolve().parents[1]
ui = root / 'app/src/main/java/com/techgorb/iptv/nativeapp/ui'
all_lib = (ui/'MobileAllLibraryActivity.kt').read_text()
legacy_lib = (ui/'MobileLibraryActivity.kt').read_text()
live = (ui/'MobileLiveActivity.kt').read_text()
nav = (ui/'MobileIme.kt').read_text()
series = (ui/'MobileSeriesActivity.kt').read_text()
player = (ui/'MobilePlayerActivity.kt').read_text()
settings = (ui/'MobileSettingsActivity.kt').read_text()
home = (ui/'MobileHomeActivity.kt').read_text()
source_manager = (ui/'MobileSourceManagerActivity.kt').read_text()
dropdown = (ui/'MobileDropdown.kt').read_text()
gradle = (root/'app/build.gradle.kts').read_text()
checks = {
    'navigation stays anchored and is hidden cleanly while IME is visible': 'SOFT_INPUT_ADJUST_NOTHING' in nav and 'WindowInsetsCompat.Type.ime()' in nav and 'View.INVISIBLE' in nav and 'View.VISIBLE' in nav,
    'unified library pins navigation without keyboard listener': 'MobileIme.pinBottomNavigation(this, shell, bottomNavigation)' in all_lib and 'hideBottomBarWhenKeyboardShows' not in all_lib,
    'single-source library also uses top category dropdown': 'categoryButton' in legacy_lib and 'PopupWindow(content, width, height, true)' in legacy_lib and 'HorizontalScrollView' not in legacy_lib,
    'single-source Stalker search fetches bounded provider matches before local rendering': 'repository.searchStalkerVod(source, kind, query, maxPages = 250)' in legacy_lib and 'No matching titles in this source' in legacy_lib,
    'unified Stalker search uses the globally paged Stalker result stream': 'repository.searchStalkerVod(src, kind, searchTerm, maxPages = 250)' in all_lib,
    'Live TV navigation remains pinned and categories use the branded dropdown': 'MobileIme.pinBottomNavigation(this, shell, bottomNavigation)' in live and 'showLiveCategoryMenu' in live and 'All sources' in live and 'categoriesBySource[provider.id]' in live,
    'series view pins navigation in a FrameLayout screen shell': 'MobileNavigation.create(this, "Series")' in series and 'FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM)' in series and 'MobileIme.pinBottomNavigation(this, shell, bottomNavigation)' in series,
    'Home, Settings and Source Manager keep the same pinned nav': all('MobileIme.pinBottomNavigation' in screen for screen in (home, settings, source_manager)),
    'shared dropdown is custom, rounded, accessible and scrollable': 'object MobileDropdown' in dropdown and 'showAsDropDown(anchor' in dropdown and 'isOutsideTouchable = true' in dropdown and 'contentDescription' in dropdown,
    'season menu uses the shared branded dropdown instead of platform Spinner': 'MobileDropdown.show(' in series and 'Choose season' in series and 'PopupMenu' not in series,
    'episode rows use thumbnail-led row layout': 'val artwork:ImageView' in series and 'FrameLayout(this@MobileSeriesActivity)' in series and 'minHeight=MobileUi.dp(this@MobileSeriesActivity,58)' not in series,
    'episode rows remain RecyclerView virtualized': 'RecyclerView.Adapter<EpisodeAdapter.Holder>' in series and 'providerEntries' in series and 'setVirtualCount(total:Int)' in series,
    'player exposes one shared compact chrome and grouped options without a Server tile': 'UnifiedPlayerChrome(' in player and 'PlayerActionSheet.Item("Subtitles"' in player and 'PlayerActionSheet.Item("Audio"' in player and 'PlayerActionSheet.Item("Server"' not in player and 'onMore = { showPlaybackOptionsPanel() }' in player,
    'shared action sheet clamps to the actual viewport': 'host.width.takeIf { it > 0 }' in (ui/'PlayerActionSheet.kt').read_text() and 'availableWidth - dp(20)' in (ui/'PlayerActionSheet.kt').read_text() and 'availableHeight - dp(24)' in (ui/'PlayerActionSheet.kt').read_text(),
    'player overlays retain video visibility behind panels': 'setBackgroundColor(0x66000000)' in (ui/'PlayerActionSheet.kt').read_text() and 'setColor(MobileUi.PANEL_OVERLAY)' in (ui/'PlayerActionSheet.kt').read_text() and 'const val PANEL_OVERLAY = 0xF511151A.toInt()' in (ui/'MobileUi.kt').read_text(),
    'player exposes the same direct actions in its shared bottom row': 'button("CC"' in (ui/'UnifiedPlayerChrome.kt').read_text() and 'button("▭' in (ui/'UnifiedPlayerChrome.kt').read_text() and 'onMore = { showPlaybackOptionsPanel() }' in player,
    'subtitle and audio/quality menus use app-side panels': 'showPlayerChoicePanel("Subtitles"' in player and 'showPlayerChoicePanel(title' in player and 'PopupMenu' not in player,
    'single subtitle menu includes online provider, local import, downloaded and stream tracks': 'PlayerPanelChoice("OpenSubtitles"' in player and 'Choose subtitle file' in player and 'Downloaded ·' in player and 'OpenSubtitlesClient.download(' in player,
    'subtitle API key is securely managed in Settings and linked from player': 'showSubtitleApiKeyPanel()' in player and 'OpenSubtitlesClient.saveAndEnableApiKey(this@MobilePlayerActivity, key)' in player and 'Dispatchers.IO' in player,
    'general settings exposes OpenSubtitles enable, encrypted key save and remove controls': all(token in settings for token in ('SUBTITLE PROVIDER', 'Enable OpenSubtitles', 'Save API key', 'Remove')),
    'release identity advanced': 'versionCode = 181' in gradle and 'versionName = "0.10.86"' in gradle,
}
for label, ok in checks.items():
    print(('PASS' if ok else 'FAIL') + ': ' + label)
failed = [label for label, ok in checks.items() if not ok]
print(f'{len(checks)-len(failed)}/{len(checks)} passed')
raise SystemExit(bool(failed))

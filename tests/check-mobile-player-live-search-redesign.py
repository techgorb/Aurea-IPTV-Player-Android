from pathlib import Path
root = Path(__file__).resolve().parents[1]
player = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobilePlayerActivity.kt").read_text()
live = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileLiveActivity.kt").read_text()
all_library = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileAllLibraryActivity.kt").read_text()
single_library = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileLibraryActivity.kt").read_text()
db = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/data/TvDatabase.kt").read_text()
nav = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileNavigation.kt").read_text()
gradle = (root / "app/build.gradle.kts").read_text()
source_manager = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileSourceManagerActivity.kt").read_text()
settings = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileSettingsActivity.kt").read_text()
manifest = (root / "app/src/main/AndroidManifest.xml").read_text()
checks = {
    "player uses shared native chrome without Media3 controller": "useController = false" in player and "UnifiedPlayerChrome(" in player and "PlayerActionSheet(" in player,
    "player options are grouped in the shared action sheet": 'showSharedPlayerSheet("Player options"' in player and all(x in player for x in ('PlayerActionSheet.Item("Audio"', 'PlayerActionSheet.Item("Subtitles"', 'PlayerActionSheet.Item("Playback speed"', 'PlayerActionSheet.Item("Aspect ratio')),
    "playback speed persists and restores between titles": 'PlaybackParameters(savedSpeed)' in player and 'putFloat("playback_speed", speed)' in player,
    "subtitle Off and provider tracks reflect selection state": 'val anySubtitleSelected = providerTracks.any' in player and '!anySubtitleSelected' in player and 'setSubtitleTrack(null)' in player and 'parameters.overrides.containsKey(group.mediaTrackGroup)' in player,
    "OpenSubtitles and local import are the first subtitle actions": player.index('PlayerPanelChoice("OpenSubtitles"') < player.index('PlayerPanelChoice("Choose subtitle file"') < player.index('PlayerPanelChoice("Subtitles off"'),
    "OpenSubtitles search uses the shared themed panel": 'showSubtitleSearchPanel()' in player and 'showSharedPlayerSheet("OpenSubtitles"' in player and 'playerActionSheet.addCustom(resultsList, 3)' in player,
    "search fields appear before search/status/results": player.index('panel.addView(query') < player.index('panel.addView(language') < player.index('panel.addView(searchButton') < player.index('panel.addView(resultStatus') < player.index('playerActionSheet.addCustom(resultsList'),
    "search supports keyboard actions": 'IME_ACTION_SEARCH' in player and 'setOnEditorActionListener' in player and 'searchButton.performClick()' in player,
    "subtitle search panel uses app styling rather than Android popup": 'showPlayerChoicePanel("Subtitles"' in player and 'showSharedPlayerSheet' in player and 'PopupMenu(' not in player,
    "provider subtitle tracks precede the saved subtitle row": player.index('providerTracks.forEach') < player.index('if (saved != null)'),
    "downloaded subtitle language persists": 'SubtitleMemory.save' in player and 'result.language' in player and '_language' in (root / 'app/src/main/java/com/techgorb/iptv/nativeapp/data/SubtitleMemory.kt').read_text(),
    "subtitle timing has earlier/later and reset actions": 'PlayerActionSheet.Item("−500 ms"' in player and 'PlayerActionSheet.Item("+500 ms"' in player and 'PlayerActionSheet.Item("Reset to default"' in player,
    "picture size is directly accessible from shared chrome": 'playerChrome.aspectButton' in player and 'onAspectRatio = { showAspectRatioMenu() }' in player,
    "Media3 and VLC expose identical picture-size modes": all(x in player for x in ('"Auto"', '"16:9"', '"4:3"', '"21:9"')) and all(x in (root / 'app/src/main/java/com/techgorb/iptv/nativeapp/ui/VlcFallbackActivity.kt').read_text() for x in ('"Auto"', '"16:9"', '"4:3"', '"21:9"')),
    "live screen retains inline preview and EPG": 'previewPlayerView = PlayerView(this)' in live and 'renderTimeline(holder.guide, programmes)' in live,
    "landscape guide retains horizontal programme scroll": 'HorizontalScrollView(this)' in live and 'horizontalGuide' in live,
    "global and source-specific search use SQLite FTS": 'db.mediaFromSources' in all_library and 'db.mediaFromSources' in single_library,
    "provider catalogue search stays out of user-facing copy": 'Search provider catalogue' not in all_library and 'Search all provider content' not in single_library,
    "FTS supports title token search and added-date ordering": 'media_search MATCH ?' in db and 'provider_added_at DESC' in db,
    "bottom navigation retains icons and labels": 'Destination("Home", R.drawable.ic_nav_home)' in nav and 'text = destination.label' in nav,
    "source manager retains credential reveal and editing": 'Reveal credentials' in source_manager and 'action("Edit")' in source_manager and 'action("Delete")' in source_manager,
    "TMDB settings retain opt-in and API-key controls": 'Enable TMDB metadata lookups' in settings and 'Set TMDB API key' in settings and 'TMDB API key' in settings,
    "candidate version remains 0.10.86 code 181": 'versionCode = 181' in gradle and 'versionName = "0.10.86"' in gradle,
}
for label, passed in checks.items():
    print(("PASS" if passed else "FAIL") + ": " + label)
if not all(checks.values()):
    raise SystemExit(1)

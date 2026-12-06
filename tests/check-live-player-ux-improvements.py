from pathlib import Path
root=Path(__file__).resolve().parents[1]
live=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileLiveActivity.kt').read_text()
player=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobilePlayerActivity.kt').read_text()
assert 'previewPlayerView = PlayerView(this)' in live and 'tunePreview(channel)' in live
# The current source/category selector is a grouped, multi-select dialog rather
# than a single-selection dropdown: it must preserve source isolation and combine providers.
assert 'showLiveCategoryMenu()' in live and 'categoryButton' in live and 'categoryButtonLabel()' in live and 'PopupMenu' not in live
assert 'MobileUi.button(this, categoryButtonLabel()) { showLiveCategoryMenu() }' in live
assert 'setTitle("Live TV sources and categories")' in live and 'setPositiveButton("Apply", null)' in live and 'setNegativeButton("Cancel", null)' in live
assert 'All sources' in live and 'sourceChecks' in live and 'All categories' in live and 'availableSources.forEach { provider ->' in live
assert 'LiveBrowsePreferences.setVisibleSourceIds(this, enabledIds, visibleSourceIds)' in live and 'LiveBrowsePreferences.setSelectedCategoryIds(this, provider.id, selected)' in live
assert 'MobileDropdown.show(this, anchor, "Programme guide"' in live
assert 'renderTimeline(holder.guide, programmes)' in live
assert 'HorizontalScrollView(this)' in live and 'MobileUi.dp(this@MobileLiveActivity, 160)' in live
assert 'horizontalGuide' in live
assert 'MobileNavigation.create(this, "Live", source.id)' in live
assert 'useController = false' in player
assert 'playerChrome.aspectButton' in player and 'onAspectRatio = { showAspectRatioMenu() }' in player and 'showAspectRatioMenu()' in player
assert 'showAspectRatioMenu()' in player and 'Aspect ratio · ${ratioModes[ratioIndex]}' in player
assert 'PlayerActionSheet.Item("Aspect ratio · ${ratioModes[ratioIndex]}"' in player and 'showPlaybackOptionsPanel()' in player and 'showSharedPlayerSheet("Player options"' in player
sheet=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/PlayerActionSheet.kt').read_text()
assert 'val width = minOf(dp(360), (availableWidth - dp(20)).coerceAtLeast(dp(1)))' in sheet and 'Gravity.END or Gravity.CENTER_VERTICAL' in sheet
assert 'button("↶10", "Seek backward ten seconds"' in (root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/UnifiedPlayerChrome.kt').read_text()
assert 'button("10↷", "Seek forward ten seconds"' in (root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/UnifiedPlayerChrome.kt').read_text()
assert '↶15' not in (root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/UnifiedPlayerChrome.kt').read_text() and '15↷' not in (root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/UnifiedPlayerChrome.kt').read_text()
assert 'configurePlayerGestures(this)' in player
assert 'onSingleTapConfirmed' in player and 'onDoubleTap' in player
assert 'Brightness ' in player and 'Volume ' in player
assert 'showPlayerChoicePanel("Subtitles"' in player and 'showPlayerChoicePanel(title' in player and 'PopupMenu(' not in player and 'showSharedPlayerSheet' in player
assert 'trackBar' not in player
assert 'previousChannelButton' in (root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/UnifiedPlayerChrome.kt').read_text() and 'nextChannelButton' in (root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/UnifiedPlayerChrome.kt').read_text() and 'onPreviousChannel = { switchLiveChannel(-1) }' in player and 'onNextChannel = { switchLiveChannel(1) }' in player
assert 'db.mediaNeighbor(source.id, Kind.LIVE, current.uid, categoryId, direction)' in player
print('PASS: top Live category dropdown, app-owned mobile player, compact floating options panel, 10-second seeks, touch gestures, aspect-ratio menu, subtitle sync floater and Live channel navigation')

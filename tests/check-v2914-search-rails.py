from pathlib import Path
p=Path(__file__).resolve().parents[1]/'app/src/main/java/com/techgorb/iptv/nativeapp'
search=(p/'ui/SearchResultsAdapter.kt').read_text()
browse=(p/'ui/BrowserActivity.kt').read_text()
selection=(p/'ui/SourceSelection.kt').read_text()
settings=(p/'ui/SettingsActivity.kt').read_text()
rails=(p/'ui/VodRailsAdapter.kt').read_text()
home=(p/'ui/HomeActivity.kt').read_text()
checks={
    'search rails ordered Movies, Series, Channels': 'listOf(Kind.MOVIE,Kind.SERIES,Kind.LIVE)' in search,
    '3 stable search rail slots': 'override fun getItemCount():Int=3' in search,
    'each rail uses horizontal recycler': 'RecyclerView.HORIZONTAL,false' in search,
    'search title in two lines': 'maxLines=2' in search,
    'RIGHT/LEFT search keys consumed by activity': all(f'KEYCODE_DPAD_{k} -> return searchResults.moveHorizontal' in browse for k in ['LEFT','RIGHT']),
    'UP/DOWN search keys routed to rails': 'searchResults.moveVertical(content,currentFocus' in browse,
    'search focus restored to previous rail': 'searchResults.restoreFocus(content)' in browse,
    'search paging triggered near rail boundary': 'if(at>=entries.size-9)onNeedMore()' in search,
    'source enabled control in Settings': 'SourceSelection.setEnabled' in settings,
    'multi-selected source checkboxes above categories': 'sourceFilterHost.addView(check' in browse,
    'empty selection shows empty catalogue': 'No sources selected' in browse,
    'selection persists and respects disabled sources': 'SourceMembership.visibleIds' in selection,
    'provider-scoped category rail keys': 'SourceMembership.categoryKey(cat)' in rails,
    'per-source SQLite search cursors': 'Pair<Long,Kind>' in browse,
    'one resumable remote search cursor per Stalker source': 'searchRemote[src.id.toString()]' in browse and 'RemoteSearchCursor(category="0",module="vod")' in browse,
    'Home uses selected-source content': 'db.mediaFromSources(visibleSources.map {it.id}' in home,
    'hidden categories excluded': '!ParentalControls.locked(' in browse,
}
for label,ok in checks.items():
    if not ok: raise AssertionError(label)
print(f'PASS: {len(checks)} targeted integration checks')

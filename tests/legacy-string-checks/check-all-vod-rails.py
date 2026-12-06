#!/usr/bin/env python3
"""Source integration guard; does not replace Android compilation or provider tests."""
from pathlib import Path
root=Path(__file__).resolve().parents[1]/'app/src/main/java/com/techgorb/iptv/nativeapp'
browser=(root/'ui/BrowserActivity.kt').read_text()
rails=(root/'ui/VodRailsAdapter.kt').read_text()
db=(root/'data/TvDatabase.kt').read_text()
provider=(root/'provider/StalkerProvider.kt').read_text()
checks={
    'All view uses per-category rails':'content.adapter=vodRails' in browser and 'vodRails.submit(railCategories)' in browser,
    'All provider feed is included as first horizontal row':'val allRow=Category(' not in browser and 'it.id!="*"' in rails,
    'All feed is not filtered by category ID':'cat.id=="*" || it.categoryId==cat.id' in browser,
    'Mixed-provider cursor retains its forward progress':'var page=(progress?.page ?: 0)+1' in browser,
    'No-directory All falls back to paged grid':'VodRailFetchPolicy.hasBrowsableCategories(categoryAdapter.data().map {it.id})' in browser,
    'Fetch only the selected category':'repository.moreStalker(source,requestedKind,cat.id,page)' in browser,
    'Mixed-content page probing is bounded':'attempts>=maxProbes' in browser and 'page++' in browser,
    'Stalled cursor can be reset':'db.resetVodPageProgress(src.id,kind,cat.id)' in browser,
    'SQLite catalog scoped by source/kind/category':'db.railMedia(source.id,requestedKind,cat.id' in browser,
    'Category requests limited':'foregroundSlot=Semaphore(VodRailPriorityPolicy.FOREGROUND_SLOTS)' in rails and 'backgroundSlot=Semaphore(VodRailPriorityPolicy.BACKGROUND_SLOTS)' in rails,
    'Visible loading and retry status':'Could not load more titles  ·  OK to retry' in rails,
    'No unbounded poster accumulation':'MAX_CACHED_CATEGORIES' in rails,
    'Evicted categories may reload':'complete.remove(eldest.key)' in rails,
    'Cancellation protected':'catch(cancel:CancellationException){interrupted=true;throw cancel}' in rails,
    'Provider mixes VOD modules':'listOf("series","vod","movie")' in provider,
    'Database cursor targeted reset':'fun resetVodPageProgress' in db,
    'Focus retains nested carousel':'fun focusAdjacentRow' in rails,
    'Loading placeholder transfers focus before hiding':'placeholderFocused' in rails and 'holder.name.requestFocus()' in rails,
    'Dynamic rails do not claim fixed-size rows':'content.setHasFixedSize(false)' in browser,
}
for name,ok in checks.items():
    if not ok:raise AssertionError(name)
print('PASS:',len(checks),'All VOD source wiring and navigation checks')

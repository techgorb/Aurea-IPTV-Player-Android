#!/usr/bin/env python3
"""Focused source contracts for v3.1.3. Android build and remote testing still required."""
from pathlib import Path
import re
root=Path(__file__).resolve().parents[1]
base=root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui'
browser=(base/'BrowserActivity.kt').read_text()
home=(base/'HomeActivity.kt').read_text()
settings=(base/'SettingsActivity.kt').read_text()
player=(base/'PlayerActivity.kt').read_text()
watch=(base/'WatchHistory.kt').read_text()
listview=(base/'TvUi.kt').read_text()
ordering=(base/'CategoryOrdering.kt').read_text()
assert 'private fun openBrowseSection(' in browser
assert 'focusCurrentCategory()' in browser
assert 'previewedCategoryKey="${browseKey()}:${catIdentity(currentCategory)}"' in browser
assert '?: categoryAdapter.data().firstOrNull {it.id=="*"}' in browser
assert 'loadingHint.text="Opening' in browser
assert 'CategoryOrdering.order(buildList {' in browser
assert 'add(Category(CategoryOrdering.RECENT,"Recently Played",currentKind))' in browser
assert 'it.id!=CategoryOrdering.RECENT' in browser
assert 'if(currentCategory?.id==CategoryOrdering.RECENT)' in browser
assert 'recentlyPlayedForSection()' in browser
assert 'db.mediaById(entry.sourceId,kind,entry.id)' in browser
assert 'CategoryOrdering.isAdult' in ordering or 'isAdult(it.name)' in ordering
assert 'private fun tuneChannelNumber()' in browser
assert 'KEYCODE_NUMPAD_0' in browser and 'Channel ${channelDigits}' in browser
assert 'source.id in visibleSourceIds' in browser
assert 'withContext(Dispatchers.IO)' in browser
assert 'override fun onIsPlayingChanged(' in browser
assert 'previewPlaceholder.text="Preview unavailable' in browser
assert 'centerFocusedRow' in listview and 'lm.scrollToPositionWithOffset(current,(list.height-holder.root.height.coerceAtLeast(1))/2)' in listview
assert 'setOnFocusChangeListener {_,focused ->' in settings and 'if(focused)selectPage(index)' in settings
assert 'private fun refreshHistory()' in home
assert '"Recently Played"' in home and '"Continue Watching"' in home
assert 'record.kind=="LIVE"' not in home
assert 'parentId:String=""' in watch and 'o.optString("parentId","")' in watch
assert 'entry.kind!="LIVE" && entry.position<5_000L' in watch
assert 'if(item.kind==Kind.LIVE)WatchHistory.save(' in player
assert 'item.categoryId,item.parentId' in player
print('PASS: 8 interaction areas (panes, preview, settings, centered focus, numbers, home history, adult order, category history)')
print('NOTE: Source contracts are not APK compilation or physical remote tests')

#!/usr/bin/env python3
"""Source-level safety checks for all-pane round trips (not a device test)."""
from pathlib import Path
src=Path(__file__).resolve().parents[1]/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/BrowserActivity.kt'
s=src.read_text()
checks={
 'Menu → section dispatch': '"Movies" -> openBrowseSection(Kind.MOVIE,false)' in s and '"Series" -> openBrowseSection(Kind.SERIES,false)' in s and '"Live TV" -> openBrowseSection(Kind.LIVE,false)' in s,
 'Fresh section opens categories': 'setNavigationState(menu=false,categoriesOpen=true)' in s and 'categoryAdapter.submit(quickCategories)' in s,
 'Immediate category focus': 'categoryAdapter.focusIndex(categories,categoryFocusIndex)' in s,
 'Async UI focus guard': 'if(categoryPreviewActive && categoryVisible &&' in s and 'searchInput.visibility!=View.VISIBLE && inside(next,content)' in s,
 'Transient menu focus does not hide categories': 'if(explicitMenuNavigation || expandedMenu)' in s,
 'Focus restoration across catalogue update': 'val keepCategoryFocus=categoryVisible && !expandedMenu' in s,
 'Async discovery activates VOD rails': 'if(!wasShowingRails && sourceShowsRails()' in s,
 'Content readiness preserves category pane': 'if((content.adapter?.itemCount ?: 0)==0)' in s and 'focusContentAfterLoad=true' in s,
 'Right moves category to content': 'enterFocusedCategoryContent()' in s and 'override fun dispatchKeyEvent(event: KeyEvent)' in s,
 'Back returns content to categories': 'if(content.hasFocus() || sortButton.hasFocus()) { showCategories(); return true }' in s,
 'Left returns category to menu': 'if(keyCode == KeyEvent.KEYCODE_DPAD_LEFT && categories.hasFocus())' in s,
 'Content → categories from first poster (menu is one more Left)': 'showCategories()' in s and 'if(kind==Kind.LIVE)showCategories() else showMenu()' not in s,
 'No checkbox focus leak into new section': 'sourceFilterFocusId=null' in s,
 'Source-aware EPG lookup': 'db.source(channel.sourceId)' in s,
 '200k Xtream import bounded': 'private val xtreamSlots=Semaphore(2)' in s and 'startXtreamImport(' in s,
 'No empty fake video surface': 'previewHost.addView(previewView' in s,
 'No key navigation during adapter callbacks': 'sourceShowsRails() && kind!=Kind.LIVE' in s,
 'Live channel Right opens Guide pane': 'if(scheduleEntry?.requestFocus()!=true) fullGuideButton.requestFocus()' in s,
 'Live EPG Left returns to highlighted channel': 'contentAdapter.focusIndex(content,lastContentFocusIndex)' in s,
 'Live EPG Back returns to channels': 'inside(currentFocus,epgPane)' in s,
 'Pending category Right honoured when rails mount': 'if(!categoryPreviewActive && focusContentAfterLoad)' in s and 'content.adapter===vodRails' in s,
}
for name,passed in checks.items(): print(('PASS' if passed else 'FAIL'), name)
assert all(checks.values()),'Pane-navigation source check failed'
print(f'PASS: {len(checks)} pane/lifecycle source checks. Android compilation and device test remain required.')

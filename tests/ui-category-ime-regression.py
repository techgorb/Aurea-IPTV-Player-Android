from pathlib import Path
root=Path(__file__).resolve().parents[1]
alllib=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileAllLibraryActivity.kt').read_text()
lib=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileLibraryActivity.kt').read_text()
live=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileLiveActivity.kt').read_text()
ime=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileIme.kt').read_text()
checks={
 'unified VOD screen exposes a top category dropdown':'categoryButton = MobileUi.button(this, \"Category' in alllib and 'showCategoryMenu()' in alllib,
 'unified VOD screen loads categories for all sources':'sources.filter { sourceId == null || it.id == sourceId }' in alllib,
 'category selection narrows to matching source':'selectedSourceId = selected.first' in alllib,
 'category selection filters SQL query':'categoryId = selectedCategoryId' in alllib,
 'single-source VOD screen retains a top dropdown':'categoryButton' in lib and 'showCategoryMenu()' in lib and 'HorizontalScrollView' not in lib,
 'live TV exposes a top category dropdown':'showLiveCategoryMenu()' in live and 'categoryButton.text' in live,
 'live TV menu groups selectable sources and categories per provider':'All sources' in live and 'All categories' in live and 'providerCategories.forEach { category ->' in live and 'LiveBrowsePreferences.setSelectedCategoryIds(this, provider.id, selected)' in live,
 'IME helper keeps navigation anchored and hides it while the keyboard is open':'SOFT_INPUT_ADJUST_NOTHING' in ime and 'WindowInsetsCompat.Type.ime()' in ime and 'View.INVISIBLE' in ime and 'View.VISIBLE' in ime,
 'unified library pins navigation to bottom overlay':'FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM)' in alllib,
 'single-source library keeps bottom navigation fixed':'MobileIme.pinBottomNavigation(this, root, bottomNavigation)' in lib,
 'live TV pins navigation to bottom overlay':'FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM)' in live,
}
for name,ok in checks.items(): print(('PASS' if ok else 'FAIL')+' '+name)
if not all(checks.values()): raise SystemExit(1)
print(f'{len(checks)}/{len(checks)} passed')

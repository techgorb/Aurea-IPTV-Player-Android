#!/usr/bin/env python3
"""Regression test for All VOD category layout and horizontal paging.
Checks code wiring only; actual device fetching still requires verification.
"""
from pathlib import Path
src=Path(__file__).resolve().parents[1]/'app/src/main/java/com/techgorb/iptv/nativeapp'
browser=(src/'ui/BrowserActivity.kt').read_text()
rails=(src/'ui/VodRailsAdapter.kt').read_text()
policy=(src/'data/VodRailFetchPolicy.kt').read_text()
checks={
    'All view has provider-only category rails': 'val railCategories=categoryAdapter.data().filter {it.id!="*" && it.id!="0" && it.id.isNotBlank()}' in browser,
    'All-catalogue row is absent': 'listOf(allRow)' not in browser and 'val allRow=Category(' not in browser,
    'No extra All header': 'contentHeader.text=if(currentCategory?.id=="*")section' in browser,
    'Sidebar All category retained': 'listOf(all)+combined.values.toList()' in browser,
    'All fallback without category directory': 'VodRailFetchPolicy.hasBrowsableCategories' in browser,
    'No hard limit on horizontal paging': 'railCap' not in rails and 'MAX_VISIBLE_RAIL_ITEMS' not in policy,
    'Rows fetch next page close to right edge': 'VodRailPriorityPolicy.needsNextPage(index,total)' in rails and 'loadMore(holder,false)' in rails,
    'Only a few cached categories': 'size>VodRailFetchPolicy.MAX_CACHED_CATEGORIES' in rails,
    'Actual views recycled': 'setRecycledViewPool(sharedPool)' in rails and ('setItemViewCacheSize(3)' in rails or 'setItemViewCacheSize(5)' in rails),
    'Request concurrency bounded': 'foregroundSlot=Semaphore(VodRailPriorityPolicy.FOREGROUND_SLOTS)' in rails and 'backgroundSlot=Semaphore(VodRailPriorityPolicy.BACKGROUND_SLOTS)' in rails,
    'Failures stop hot-loop retries': 'failedCategories' in rails and 'key in failedCategories' in rails,
    'Manual retry is available': 'failedCategories.remove(holder.categoryId)' in rails,
    'Source/kind/sort cache separation': '${activeSource?.id}:${kind.name}:${vodSort.name}' in browser,
    'Successful partial pages append, not replace': 'holder.adapter.appendUnique(unique)' in rails,
}
for label,ok in checks.items():
    if not ok: raise AssertionError(label)
print(f'PASS: {len(checks)} category-rails and horizontal paging checks')

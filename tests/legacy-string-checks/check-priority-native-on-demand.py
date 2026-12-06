#!/usr/bin/env python3
"""Focused source checks. Device/compiler verification must run separately."""
from pathlib import Path
root=Path(__file__).resolve().parents[1]/'app/src/main/java/com/techgorb/iptv/nativeapp'
rails=(root/'ui/VodRailsAdapter.kt').read_text()
browser=(root/'ui/BrowserActivity.kt').read_text()
source=(root/'data/CatalogRepository.kt').read_text()
checks={
    'reserved foreground capacity':'foregroundSlot=Semaphore(VodRailPriorityPolicy.FOREGROUND_SLOTS)' in rails,
    'background budget':'backgroundSlot=Semaphore(VodRailPriorityPolicy.BACKGROUND_SLOTS)' in rails,
    'promote selected background request':'holder.promoteWhenCancelled=true' in rails and 'holder.job?.cancel()' in rails,
    'cancel preceding foreground owner':'foregroundOwner?.let { previous ->' in rails and 'previous.job?.cancel()' in rails,
    'restart selected category after promotion':'shouldResumeAfterPromotion' in rails,
    'cancel stale source jobs':'activeJobs.toList().forEach {it.cancel()}' in rails,
    'recycled holders release cancelled-job ownership immediately':'val oldJob=holder.job' in rails and 'holder.job=null' in rails and 'oldJob?.cancel()' in rails,
    'no duplicate virtual All row':'val allRow=Category(' not in browser,
    'category-first horizontal rails':'vodRails.submit(railCategories)' in browser,
    'no fixed title count limit':'MAX_VISIBLE_RAIL_ITEMS' not in rails,
    'next-page focus continuation':'holder.adapter.focusIndex(holder.horizontal,anchor+1)' in rails,
    'persisted offset survives cache eviction':'VodRailPriorityPolicy.nextOffset' in rails,
    'lazy provider page requests':'repository.moreStalker(source,requestedKind,cat.id,page)' in browser,
    'one-page-per-category rather than full VOD crawl':'p.catalogSample(module,id,1,names)' in source and 'pending.chunked(16)' in source,
    'native D-pad guardrails':'vodRails.focusAdjacentRow' in browser and 'vodRails.isFirstColumn' in browser,
}
for label,ok in checks.items():
    if not ok:raise AssertionError(label)
print('PASS:',len(checks),'native on-demand, foreground priority, D-pad guardrail source checks')

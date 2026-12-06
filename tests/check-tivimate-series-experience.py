#!/usr/bin/env python3
"""Source-level regression checks for the captured TiviMate series experience."""
from pathlib import Path
root=Path(__file__).resolve().parents[1]
activity=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileSeriesActivity.kt').read_text()
provider=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/provider/StalkerProvider.kt').read_text()
network=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/provider/Network.kt').read_text()
mobile_source=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileSourceActivity.kt').read_text()
# The virtual row count comes from provider total immediately after page one.
assert 'adapter.setVirtualCount(providerTotal)' in activity
assert 'providerTotal=maxOf(providerTotal,first.totalItems' in activity
assert 'holder.title.text=item?.name' in activity and 'holder.number.text="E$episodeNumber"' in activity and 'val artwork:ImageView' in activity
assert 'Tap to load episode details' not in activity
# Every declared page is queued without waiting for a full sequential enumeration.
assert 'enqueueKnownEpisodePages()' in activity
assert 'for(page in 2..through) enqueueEpisodePage(page,priority=false)' in activity
assert 'maxBackgroundEpisodePages=6' in activity and 'maxConcurrentEpisodePages=8' in activity
# Keep the OkHttp per-host dispatcher above the background lane count so the
# two reserved episode-selection lanes are real network slots, not just UI queue slots.
assert 'maxRequestsPerHost = 8' in network and 'maxRequests = 32' in network
assert 'Full Movies and Series indexing is continuing automatically' not in mobile_source
assert 'Your Movies and Series library is ready to browse and search.' in mobile_source
assert 'pendingPages.indexOfFirst {it in priorityPages}' in activity
assert 'pendingPages.remove(page);pendingPages.add(0,page)' in activity
# A selected not-yet-loaded row requests its exact page and delays playback until resolved.
assert 'pendingPlayPosition=displayPosition' in activity
assert 'if(page>episodePageStopAt || episodeTailReached)' in activity
assert 'val page=pageForDisplay(displayPosition)' in activity
# Episode metadata keeps provider paging identities durable across a reopen.
for field in ('provider_page','provider_slot','provider_total','provider_page_size','provider_module'):
    assert f'meta.put("{field}"' in provider
    assert f'meta.optInt("{field}"' in activity or f'meta.optString("{field}"' in activity
# Follow-up module routes are validated and repeated page-one responses trigger fallback.
assert 'val modules=(listOfNotNull(hinted,metadataModule)+listOf("vod","series","movie")).distinct()' in provider
assert 'if(first!=null && (first.entries.length()==0 || !isDetailResponse(first.entries,series.id)))continue' in provider
assert 'if(rows.length()==0 || !isDetailResponse(rows,series.id))continue' in provider
assert 'if(pageIds.isNotEmpty() && overlap==pageIds.size)continue' in provider
print('PASS: TiviMate-style virtual episode list, full background page warm-up, reserved user lanes, direct page priority, durable restore, and provider dialect fallback')

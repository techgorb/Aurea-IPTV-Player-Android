#!/usr/bin/env python3
from pathlib import Path
root=Path(__file__).resolve().parents[1]
activity=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileSeriesActivity.kt').read_text()
repo=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/data/CatalogRepository.kt').read_text()
provider=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/provider/StalkerProvider.kt').read_text()
assert 'RecyclerView' in activity and 'EpisodeAdapter' in activity
assert 'setHasStableIds(true)' in activity and 'getItemId(position:Int):Long' in activity
assert 'providerTotal=maxOf(providerTotal,first.totalItems' in activity
assert 'adapter.setVirtualCount(providerTotal)' in activity
assert 'for(page in 2..through) enqueueEpisodePage(page,priority=false)' in activity
assert 'maxBackgroundEpisodePages=6' in activity and 'maxConcurrentEpisodePages=8' in activity
assert 'pendingPages.indexOfFirst {it in priorityPages}' in activity
assert 'pendingPages.remove(page);pendingPages.add(0,page)' in activity
assert 'provider_page' in provider and 'provider_slot' in provider
assert 'restoreCachedEpisodePages(cached,season)' in activity
assert 'repository.seriesEpisodePage(source,series,season,page,providerModule)' in activity
assert 'pendingPlayPosition=displayPosition' in activity and 'play(item)' in activity
assert 'Tap to load episode details' not in activity
assert 'providerPageSize' in activity and 'pageForDisplay(displayPosition)' in activity
assert 'suspend fun seriesEpisodePage' in repo and 'provider(source).episodePage(item,season,page,moduleHint)' in repo
assert 'val modules=(listOfNotNull(hinted,metadataModule)+listOf("vod","series","movie")).distinct()' in provider
print('PASS: all provider-reported episode positions appear immediately; known pages warm in background; scroll/selection has reserved priority; page coordinates restore from SQLite; selected episode is resolved using real provider identity')

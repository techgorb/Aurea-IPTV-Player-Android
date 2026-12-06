#!/usr/bin/env python3
"""Static wiring assertions for v2.8.7. No Android build/device claims."""
from pathlib import Path
r=Path(__file__).resolve().parents[1]
src=r/'app/src/main/java/com/techgorb/iptv/nativeapp'
read=lambda x:(src/x).read_text()
p=read('provider/StalkerProvider.kt')
repo=read('data/CatalogRepository.kt')
db=read('data/TvDatabase.kt')
browser=read('ui/BrowserActivity.kt')
rails=read('ui/VodRailsAdapter.kt')
setup=read('ui/SourceActivity.kt')
policy=read('data/VodRailFetchPolicy.kt')
assert 'object StalkerVodRoute' in p and 'StalkerVodRoute.decode(category)' in p
assert 'StalkerVodRoute.key(module,selected)' in p
assert '"is_serial"' in p and 'arrayValue(v.opt("series"))' in p
assert 'StalkerVodQuery.dual(category,page)' in p and 'StalkerVodQuery.wildcard(page)' in p
assert 'pageMatchQuality' in p and 'workingQueries' in p
assert 'size>128' in p and 'catalogHeader(module:String)' in p
assert 'listOf("vod","movie","series")' in p
assert 'oldVersion < 9' in db and '"iptv_native.db", null, 14' in db
assert 'DELETE FROM vod_categories' in db and 'DELETE FROM vod_page_progress' in db
assert 'val movie=read("movie")' in db and 'val series=read("series")' in db
assert '"Movies" to movieCount' in setup and '"Series" to seriesCount' in setup
assert '"Mixed VOD · provider"' in setup and '"Movies / VOD"' not in setup
assert 'repository.discoverStalkerCategories(source,currentKind)' in browser
assert 'MAX_FOREGROUND_EMPTY_KIND_PROBES' in browser and 'MAX_BACKGROUND_EMPTY_KIND_PROBES' in browser
assert 'loadPage(category,offset,pageSize,foreground)' in rails
assert 'repository.searchStalkerVodAll(src,term)' in browser
assert 'provider(source).searchVodAll(term,4)' in repo
assert 'MAX_FOREGROUND_EMPTY_KIND_PROBES = 8' in policy
assert 'MAX_BACKGROUND_EMPTY_KIND_PROBES = 2' in policy
assert 'All VOD' not in browser or 'listOf(all)+combined.values.toList()' in browser
wrapper=r/'gradle/wrapper/gradle-wrapper.jar'
assert wrapper.exists() and wrapper.stat().st_size>30_000
print('PASS: 22 route/count/migration/search/priority/wrapper integration checks (static)')

from pathlib import Path
root = Path(__file__).resolve().parents[1]
source = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileLibraryActivity.kt").read_text()
all_library = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileAllLibraryActivity.kt").read_text()
gradle = (root / "app/build.gradle.kts").read_text()
repo = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/data/CatalogRepository.kt").read_text()
stalker = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/provider/StalkerProvider.kt").read_text()
worker = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/data/StalkerCatalogIndexWorker.kt").read_text()
db = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/data/TvDatabase.kt").read_text()
checks = {
    "single-source search uses full-text local index": "db.mediaFromSources(" in source and "query = query, categoryId = selectedCategory" in source,
    "unified all-source search uses the same full-text index": "db.mediaFromSources(ids, kind" in all_library and "query = searchTerm" in all_library,
    "no user-visible provider catalogue search button": "Search all provider content" not in source and "Search provider catalogue" not in all_library,
    "no foreground provider search action remains": "searchEntireSource" not in source and "searchProviderCatalogues" not in all_library,
    "Stalker setup samples category first pages and avoids a blocking deep crawl": "prepareStalkerVod(source)" in worker and "catalogSample(module,id,1" in repo and "indexStalkerVodBatch(source, maxPages = 60)" not in worker,
    "Stalker indexer is persisted and resumable": "stalkerIndexProgress(source.id,route.id)" in repo and "stalker_index_progress" in db,
    "Stalker worker continuation is unique and network constrained": "enqueueUniqueWork" in worker and "NetworkType.CONNECTED" in worker,
    "provider-added date is parsed and sorted": "provider_added_at" in db and "providerAddedAt" in (root / "app/src/main/java/com/techgorb/iptv/nativeapp/data/Models.kt").read_text() and "providerAddedAt=addedAt" in (root / "app/src/main/java/com/techgorb/iptv/nativeapp/provider/XtreamProvider.kt").read_text(),
    "FTS4 index is built and maintained": "USING fts4" in db and "media_search MATCH ?" in db,
    "global Stalker search uses the captured vod/category=0 endpoint": 'searchVodPage("vod",term,page,"0")' in repo and 'searchStalkerVodGlobal' in repo,
    "all Stalker provider search helpers share the global VOD route": 'searchVodPage("vod",query,page,"0")' in stalker and 'return searchVodAll(query,maxPages).filter {it.kind==kind}' in stalker,
    "per-kind library searches filter the same global page stream": 'searchStalkerVodGlobal(source,term,maxPages).filter {it.kind==kind}' in repo,
    "provider ignoring search cannot trigger a whole-catalogue crawl": 'consecutiveUnmatchedPages>=2' in repo,
    "version bumped to current candidate 0.10.86 code 181": 'versionCode = 181' in gradle and 'versionName = "0.10.86"' in gradle,
}
for label, ok in checks.items():
    print(f"{'PASS' if ok else 'FAIL'}: {label}")
if not all(checks.values()):
    raise SystemExit(1)

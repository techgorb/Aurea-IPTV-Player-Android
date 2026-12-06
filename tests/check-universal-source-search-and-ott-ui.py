from pathlib import Path
root=Path(__file__).resolve().parents[1]
ui=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileLibraryActivity.kt').read_text()
all_ui=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileAllLibraryActivity.kt').read_text()
repo=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/data/CatalogRepository.kt').read_text()
worker=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/data/StalkerCatalogIndexWorker.kt').read_text()
checks={
 'M3U catalogue is imported by the source scan, not by a search button': 'SourceType.M3U' in repo and 'M3uProvider' in repo and 'Search all provider content' not in ui,
 'Xtream catalogue uses bounded streaming import': 'streamItems(kind' in repo and 'onBatch' in repo,
 'Stalker catalogue category warm-up is scheduled automatically in the background': 'prepareStalkerVod(source)' in worker and 'schedule(context' in worker and 'indexStalkerVodBatch' not in worker,
 'all catalogue search is local full-text search': 'db.mediaFromSources' in ui and 'db.mediaFromSources' in all_ui,
 'provider search remains invisible to the user': 'Search provider catalogue' not in all_ui and 'Search all provider content' not in ui,
 'OTT two-column poster grid': 'GridLayoutManager(this@MobileLibraryActivity, when {' in ui and 'screenWidthDp >= 700' in ui,
 'Coil artwork loading': 'holder.poster.load(posterUrl)' in ui and 'TmdbClient.cachedArtwork(this@MobileLibraryActivity, item)' in ui,
 'poster placeholder': 'GradientDrawable.Orientation.TL_BR' in ui,
}
for name,ok in checks.items(): print(('PASS' if ok else 'FAIL')+' '+name)
if not all(checks.values()): raise SystemExit(1)

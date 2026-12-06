"""Source contracts for bounded 200K+ catalog imports.
This is NOT an Android instrumented test or a full Gradle compiler run.
"""
from pathlib import Path
root=Path(__file__).resolve().parents[1]
provider=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/provider/XtreamProvider.kt').read_text()
repository=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/data/CatalogRepository.kt').read_text()
browser=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/BrowserActivity.kt').read_text()
rails=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/VodRailsAdapter.kt').read_text()
source=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/SourceActivity.kt').read_text()
m3u=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/provider/M3uProvider.kt').read_text()
network=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/provider/Network.kt').read_text()
db=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/data/TvDatabase.kt').read_text()
checks={
    'Xtream stream uses a forward-only JSON reader': 'JsonReader(InputStreamReader' in provider and 'reader.beginArray()' in provider,
    'Xtream item import does not materialize provider JSON array': 'Network.array("$api&action=$action$suffix"' not in provider,
    'Xtream bounded batch size': 'batchSize: Int = 300' in provider and 'batchSize.coerceIn(50,500)' in provider,
    'Xtream Live import streams batches without accumulating a complete channel list': 'channels.addAll(p.items' not in repository and 'contentKinds=listOf(Kind.LIVE,Kind.MOVIE,Kind.SERIES)' in repository and 'p.streamItems(kind)' in repository,
    'Xtream VOD import writes streamed batches to staged SQLite scan': 'p.streamItems(kind)' in repository and 'db.putScanMedia(session,labelled)' in repository,
    'Xtream marks VOD scan complete only after successful stream commit': 'db.commitScan(session,source.id,kinds)' in repository and 'verifiedXtreamVod.forEach' in repository and 'db.putScanMedia(session,labelled)' in repository,
    'At most two concurrent category streams': 'xtreamSlots=Semaphore(2)' in browser and 'xtreamSlots.withPermit' in browser,
    'Large category returns the first cached batch before network completion': 'withTimeoutOrNull(2_500L) {first.await()}' in browser,
    'Rows can refresh without replacing all carousels': 'onExternalRowsAvailable' in rails and 'loadMore(holder,holder.adapter.itemCount==0)' in rails,
    'M3U remains streaming and bounded': 'Network.lines(' in m3u and 'ArrayList<MediaEntry>(200)' in m3u and 'batch.size >= 200' in m3u,
    'Network stream retains resource-safe closing': 'return@withContext response.use { block(it) }' in network and 'try { reader(input) } finally { input.close() }' in network and 'call.cancel()' in network,
    'Scanner shows dynamic progress': 'progressLabel.text=message' in source and 'Indexed $indexed playlist entries' in repository,
    'Long-series parent index present on existing upgraded databases': 'idx_media_parent' in db and 'if (oldVersion < 15)' in db,
    'Import does not replace existing media after a failed Xtream category fallback': 'liveResult?.error!=null && db.count(source.id,Kind.LIVE)>0' in repository and 'previous channels were kept' in repository,
}
for key,ok in checks.items():
    if not ok: raise AssertionError(key)
print(f'PASS {len(checks)} large-library source contracts; NOT an Android build or real 200K provider test')

from pathlib import Path

root = Path(__file__).resolve().parents[1]
base = root / "app/src/main/java/com/techgorb/iptv/nativeapp"
read = lambda rel: (base / rel).read_text()
provider = read("provider/StalkerProvider.kt")
m3u = read("provider/M3uProvider.kt")
repo = read("data/CatalogRepository.kt")
db = read("data/TvDatabase.kt")
live = read("ui/MobileLiveActivity.kt")
manifest = (root / "app/src/main/AndroidManifest.xml").read_text()
home = read("ui/MobileHomeActivity.kt")
per_source = read("ui/MobileLibraryActivity.kt")
all_source = read("ui/MobileAllLibraryActivity.kt")

checks = {
    "Stalker Live genre directory is queried independently": "suspend fun liveCategories()" in provider and "val liveCategories=try {p.liveCategories()}" in repo,
    "Live genre directory persists before channel import": "db.putLiveCategories(source.id,liveCategories)" in repo and "fun putLiveCategories" in db,
    "Live category view unions provider directory and observed channel groups": "UNION ALL SELECT category_id AS cid,category_name AS nm,1 AS priority FROM media_category_memberships" in db and "SELECT id AS cid,name AS nm,0 AS priority FROM vod_categories" in db,
    "Stalker Live parser accepts alternate provider genre fields": 'listOf("tv_genre_id","genre_id","genre","category_id","cat_id","category")' in provider,
    "category-scoped Stalker paging assigns requested genre when row omits it": "parse(first.entries, categoryNames, genre)" in provider and "parse(next.entries,categoryNames,genre)" in provider,
    "Live category labels prefer the portal directory over fallback labels": "MAX(CASE WHEN priority=0 THEN NULLIF(nm,'') END)" in db and "0 AS priority FROM vod_categories" in db,
    "generic Stalker global channel list falls back to category-scoped lists": "if(allRows.isNotEmpty() && allHasGroups) return allRows" in provider and "for(category in categoryRows)" in provider and "if(rows.isNotEmpty() && (hasCategorizedRows || categoryRows.isEmpty())) return rows.values.toList()" in provider,
    "existing Stalker imports recover genre directory once on Live-screen open": "recoverStalkerLiveCategories(provider)" in live and "val repairKey = \"stalker_live_categories_repaired_v2_${providerSource.id}\"" in live and "activeProvider.liveCategories()" in live and "provider.channels(directory)" in live and "db.putMedia(batch)" in live and "stalker_live_categories_repaired_v2_${providerSource.id}" in live,
    "Stalker upgrade recovery is one-time per source and repairs stale local category rows": "val repairKey = \"stalker_live_categories_repaired_v2_${providerSource.id}\"" in live and "prefs.getBoolean(repairKey, false)" in live and "getSharedPreferences(\"native_tv_sources\", MODE_PRIVATE)" in live and "putBoolean(repairKey, true)" in live,
    "M3U Live categories accept group-title, group and category attributes": 'listOf("group-title", "group", "category")' in m3u and '?: "General"' in m3u,
    "phone Live Activity handles orientation without Activity recreation": 'android:configChanges="orientation|screenSize|keyboardHidden"' in manifest and "override fun onConfigurationChanged" in live,
    "rotation detaches old surface and reattaches the existing preview player": "previewPlayerView.player = null" in live and "player = retained" in live and "buildScreen()" in live and "previewPlayerView" in live,
    "search and category reload no longer clear selection or release preview": "private fun reload()" in live and "releasePreviewPlayer()" not in live[live.index("private fun reload()"):live.index("private fun loadMore()")],
    "reload restores visible selected row while keeping off-filter playback alive": "selectedChannel?.takeIf { selected -> page.rows.any { it.sourceId == selected.sourceId && it.uid == selected.uid } }" in live and "selectedPrograms" in live,
    "search watcher is suppressed during rotation restoration": "suppressSearchWatcher" in live,
    "scroll prefetch never fires against an empty channel list": "itemCount > 0 && manager.findLastVisibleItemPosition()" in live,
    "rotation restores the correct tuning / buffering status": '"Buffering ${channel.name}…"' in live and '"Tuning ${channel.name}…"' in live,
    "preview player still releases when leaving the Live Activity": "override fun onStop()" in live and "shouldRetainLivePreviewInBackground()" in live and "releasePreviewPlayer()" in live[live.index("override fun onStop()"):live.index("override fun onDestroy()") ],
    "reselecting the selected channel retries after an ended or idle preview": "previewState == Player.STATE_IDLE || previewState == Player.STATE_ENDED" in live,
    "Home search scopes every provider type to enabled sources": "SourceSelection.enabled(this, db.sources())" in home and "db.mediaFromSources(ids, Kind.MOVIE" in home and "db.mediaFromSources(ids, Kind.SERIES" in home and "db.mediaFromSources(ids, Kind.LIVE" in home,
    "Home uses one global Stalker VOD search page stream and groups both content types": 'searchStalkerVodPage(source, token, "vod", page, "0")' in home and "when (item.kind)" in home and 'Kind.MOVIE -> movieRows' in home and 'Kind.SERIES -> seriesRows' in home,
    "Xtream provider-side search supplements local indexed search for each type": "for (kind in listOf(Kind.MOVIE, Kind.SERIES, Kind.LIVE))" in home and "XtreamProvider(apiSource).searchItems(kind, token)" in home and "XtreamM3uApiCapability.providerSource(this@MobileHomeActivity, source)" in home,
    "per-source and unified library search retain local full-text search for M3U and all other sources": "db.media(source.id, kind" in per_source and "db.mediaFromSources(ids, kind" in all_source,
}
for label, ok in checks.items():
    print(f"{'PASS' if ok else 'FAIL'}: {label}")
if not all(checks.values()):
    raise SystemExit(1)
print("PASS: 0.10.21 Live category, preview continuity and all-source search contracts")

# Validate the Stalker Live category query with the same tables, placeholders and SQL expression.
import sqlite3
conn = sqlite3.connect(":memory:")
conn.executescript("CREATE TABLE vod_categories(source_id INTEGER,kind TEXT,id TEXT,name TEXT); CREATE TABLE media_category_memberships(source_id INTEGER,kind TEXT,uid TEXT,category_id TEXT,category_name TEXT);")
conn.executemany("INSERT INTO vod_categories VALUES(?,?,?,?)", [(1,"LIVE","4","News"),(1,"LIVE","5","Sports")])
conn.executemany("INSERT INTO media_category_memberships VALUES(?,?,?,?,?)", [(1,"LIVE","a","4","Other"),(1,"LIVE","b","6","Movies"),(1,"LIVE","c","0","Other")])
sql = "SELECT cid,COALESCE(MAX(CASE WHEN priority=0 THEN NULLIF(nm,'') END),MAX(NULLIF(nm,'')),cid) AS label FROM (SELECT id AS cid,name AS nm,0 AS priority FROM vod_categories WHERE source_id=? AND kind=? UNION ALL SELECT category_id AS cid,category_name AS nm,1 AS priority FROM media_category_memberships WHERE source_id=? AND kind=?) WHERE cid IS NOT NULL AND cid NOT IN ('','0','*') GROUP BY cid ORDER BY label COLLATE NOCASE"
actual = conn.execute(sql, (1,"LIVE",1,"LIVE")).fetchall()
assert actual == [("6","Movies"),("4","News"),("5","Sports")], actual
print("PASS: Stalker Live category SQL returns directory-only groups and authoritative names")

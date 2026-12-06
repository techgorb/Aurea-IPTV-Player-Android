from pathlib import Path

root = Path(__file__).resolve().parents[1]
base = root / "app/src/main/java/com/techgorb/iptv/nativeapp"
all_library = (base / "ui/MobileAllLibraryActivity.kt").read_text()
player = (base / "ui/MobilePlayerActivity.kt").read_text()
series = (base / "ui/MobileSeriesActivity.kt").read_text()
repository = (base / "data/CatalogRepository.kt").read_text()
network = (base / "provider/Network.kt").read_text()
xtream = (base / "provider/XtreamProvider.kt").read_text()

checks = {
    "reported compiler errors are corrected in source":
        "categoryRows = emptyList()" not in all_library
        and "import com.techgorb.iptv.nativeapp.provider.StalkerProvider" in series
        and "reader: suspend (java.io.InputStream) -> T" in network
        and "onBatch: suspend (List<MediaEntry>) -> Unit" in xtream
        and "val emitBatch: suspend (List<MediaEntry>) -> Unit" in repository,
    "unified Movies/Series view expands Stalker catalogues in bounded background chunks":
        "repository.expandStalkerCategories(src, kind, count = 2)" in all_library,
    "selected Stalker category requests the next provider pages":
        "repository.loadMoreStalkerCategory(" in all_library and "selectedForSource" in all_library,
    "provider Stalker search supplements local FTS search":
        "repository.searchStalkerVod(src, kind, searchTerm, maxPages = 250)" in all_library,
    "Stalker continuation state keeps loading pages available beyond the first sample":
        "hasMore = rawPage.size == 80 || providerCanLoadMore" in all_library and "More provider categories are available" in all_library,
    "newly indexed rows are deduplicated when pages are appended":
        "seenIds.add(key(it))" in all_library and "val additions = items.filter { seenIds.add(key(it)) }" in all_library,
    "unified view re-queries the local index after provider fetch":
        all_library.index("db.mediaFromSources(ids, kind") < all_library.index("repository.searchStalkerVod(src, kind, searchTerm, maxPages = 250)")
        and all_library.index("repository.searchStalkerVod(src, kind, searchTerm, maxPages = 250)") < all_library.index("val refreshed = withContext(Dispatchers.IO)"),
    "category dropdown is shown on the unified VOD screen":
        "showCategoryMenu()" in all_library and "categoryButton" in all_library,
    "Movies/Series posters use a compact three-column phone grid":
        "resources.configuration.screenWidthDp >= 360 -> 3" in all_library,
    "playback options use the shared themed action sheet":
        'showSharedPlayerSheet("Player options"' in player
        and 'PlayerActionSheet.Item("Subtitles"' in player and 'PlayerActionSheet.Item("Audio"' in player
        and 'PlayerActionSheet.Item("Playback speed"' in player
        and 'PlayerActionSheet.Item("Aspect ratio' in player,
    "playback UI does not expose provider credentials":
        'source.password' not in player and 'tile("Server"' not in player and 'Playback unavailable · check source or stream' not in player,
    "gesture drags cancel pending tap recognition":
        'MotionEvent.ACTION_CANCEL' in player and 'completedMode == 0' in player,
    "shared chrome exposes 10-second transport buttons":
        'button("↶10"' in (base / "ui/UnifiedPlayerChrome.kt").read_text()
        and 'button("10↷"' in (base / "ui/UnifiedPlayerChrome.kt").read_text()
        and '↶15' not in (base / "ui/UnifiedPlayerChrome.kt").read_text()
        and '15↷' not in (base / "ui/UnifiedPlayerChrome.kt").read_text(),
}

for label, ok in checks.items():
    print(("PASS" if ok else "FAIL") + ": " + label)
if not all(checks.values()):
    raise SystemExit(1)

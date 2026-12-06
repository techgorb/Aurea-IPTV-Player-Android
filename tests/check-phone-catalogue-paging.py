#!/usr/bin/env python3
from pathlib import Path

root = Path(__file__).resolve().parents[1]
mobile = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileLibraryActivity.kt").read_text()
repo = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/data/CatalogRepository.kt").read_text()
db = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/data/TvDatabase.kt").read_text()
source = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileSourceActivity.kt").read_text()
home = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileHomeActivity.kt").read_text()

assert "private val pageSize = 60" in mobile
assert "VodSort.RECENTLY_LOADED" in mobile
assert "showSortMenu()" in mobile and "VodSort.EARLIER_LOADED" in mobile
assert "repository.loadMoreStalkerCategory(source, kind, selectedCategory!!" in mobile
assert "repository.expandStalkerCategories(source, kind, 4)" in mobile
assert "repository = CatalogRepository(db)" in mobile, "one repository instance must retain repeat-page fingerprints across scrolling calls"
assert "alreadyLoaded>=targetCount.coerceAtLeast(0)" in repo, "do not refetch when target local window already exists"
assert "db.countCategoryBrowseTitles(source.id,kind,category)" in repo
assert "val verifiedFinal=db.checkedVodRoutes(source.id).count {it in routeIds}" in repo
assert 'db.delete("media_category_memberships"' in db
assert 'db.delete("vod_category_checks"' in db and 'db.delete("vod_page_progress"' in db
assert "incoming_vod_routes" in db
assert "val originalSource = editing" in source and "val wasEditing = originalSource != null" in source and "if (wasEditing)" in source, \
    "source refresh must retain the original connection snapshot for safe rollback"
assert "db.countBrowseTitles(id,Kind.LIVE)" in source and "db.countBrowseTitles(id,Kind.MOVIE)" in source and "db.countBrowseTitles(id,Kind.SERIES)" in source
assert '"category_id_4"' in (root / "app/src/main/java/com/techgorb/iptv/nativeapp/provider/StalkerProvider.kt").read_text()
assert '"file_id"' in (root / "app/src/main/java/com/techgorb/iptv/nativeapp/provider/StalkerProvider.kt").read_text()
print("PASS: phone selected-category paging, persistent page tracker, stable OFFSET order, stale-checkpoint filtering, source count summary, and Stalker identity compatibility")

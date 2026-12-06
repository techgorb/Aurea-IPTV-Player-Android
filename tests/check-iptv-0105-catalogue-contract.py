#!/usr/bin/env python3
"""Focused regression checks for the current TiviMate-style catalogue/search contract."""
from pathlib import Path
import sqlite3

root = Path(__file__).resolve().parents[1]
src = root / "app/src/main/java/com/techgorb/iptv/nativeapp"
db = (src / "data/TvDatabase.kt").read_text()
repo = (src / "data/CatalogRepository.kt").read_text()
worker = (src / "data/StalkerCatalogIndexWorker.kt").read_text()
provider = (src / "provider/StalkerProvider.kt").read_text()
models = (src / "data/Models.kt").read_text()
mobile = (src / "ui/MobileLibraryActivity.kt").read_text()
all_mobile = (src / "ui/MobileAllLibraryActivity.kt").read_text()
backup = (src / "data/FullBackupManager.kt").read_text()
gradle = (root / "app/build.gradle.kts").read_text()

# Exercise the same SQLite FTS4 grammar used by ftsExpression(): extra provider
# labels (language, quality and year) must not hide a title match.
con = sqlite3.connect(":memory:")
con.execute("CREATE VIRTUAL TABLE media_search USING fts4(source_id,kind,uid,name,tokenize=unicode61)")
variants = [
    "Game of Thrones",
    "Game of Thrones (HIN)",
    "Game of thrones -4k",
    "EN- Game of Thrones",
    "AR-Game of thrones",
    "Game of thrones 2012",
    "EN-Game of thrones -4k (2012)",
]
for i, name in enumerate(variants, 1):
    con.execute("INSERT INTO media_search(rowid,source_id,kind,uid,name) VALUES(?,?,?,?,?)",
                (i, 5, "MOVIE", str(i), name))
expr = "name:game* AND name:of* AND name:thrones*"
found = con.execute("SELECT name FROM media_search WHERE media_search MATCH ?", (expr,)).fetchall()
assert {row[0] for row in found} == set(variants), found
print("PASS: SQLite FTS4 returns all language/4K/year title variants")

# Provider chronology must outrank local row order. Missing timestamps use a
# deterministic first-seen/rowid fallback and are never invented as provider dates.
con.execute("CREATE TABLE media_order(rowid INTEGER PRIMARY KEY, provider_added_at INTEGER)")
con.executemany("INSERT INTO media_order(rowid,provider_added_at) VALUES(?,?)",
                [(1, 0), (2, 1760000000), (3, 1761000000), (4, 0)])
ordered = [r[0] for r in con.execute(
    "SELECT rowid FROM media_order ORDER BY CASE WHEN provider_added_at>0 THEN 1 ELSE 0 END DESC, provider_added_at DESC, rowid DESC")]
assert ordered == [3, 2, 4, 1], ordered
print("PASS: recently-added sort uses provider timestamps, with rowid fallback only when dates are absent")

assert "USING fts4(source_id,kind,uid,name,tokenize=unicode61)" in db
assert "media_search MATCH ?" in db and "ftsExpression(search)" in db
assert "provider_added_at=CASE WHEN ?>0 THEN ? ELSE provider_added_at END" in db
assert "provider_added_at DESC" in db
assert "fun mediaFromSources" in db
print("PASS: full-text index is source/kind scoped, maintained on media updates, and preserves known provider dates")

# Match the captured TiviMate setup behaviour: sample page 1 for each discovered
# category and persist its provider total, then use global provider-side search and
# on-demand category pagination. Do not deep-crawl every 150K+ row before search.
assert "prepareStalkerVod(source)" in worker
assert "fun prepareStalkerVod" in repo
assert "catalogSample(module,id,1" in repo
assert "page_size INTEGER NOT NULL DEFAULT 0" in db
assert 'ensureColumn(db, "stalker_index_progress", "page_size"' in db
assert "page_size" in backup and "pageSize,pageSize" in backup
assert "round.map { route -> async(Dispatchers.IO)" in repo
assert "modulesWithRoutes" in repo and 'raw.add(Category("$module::0", "All"' in repo
assert "catalog_revision" in worker
assert "searchVodPage" in repo or "searchVodPage" in (src / "provider/StalkerProvider.kt").read_text()
print("PASS: Stalker setup samples and checkpoints every category's first page; global provider search and on-demand pages remain the responsive retrieval path")

for screen in (mobile, all_mobile):
    assert "showSortMenu()" in screen
    assert "VodSort.RECENTLY_LOADED" in screen
    assert "VodSort.EARLIER_LOADED" in screen
    assert "Name · A to Z" in screen
    assert "Newly added" in screen
    assert "Oldest added" in screen
assert "Search all provider content" not in mobile and "Search provider catalogue" not in all_mobile
assert "catalogue_sort_source_${source.id}_${kind.name}" in mobile
assert "catalogue_sort_all_${kind.name}" in all_mobile
assert "db.mediaFromSources" in mobile and "db.mediaFromSources" in all_mobile
print("PASS: phone library screens expose sort options and keep provider indexing/search backend-only")

assert 'versionCode = 181' in gradle and 'versionName = "0.10.86"' in gradle
print("PASS: app source version is 0.10.86 / code 181")

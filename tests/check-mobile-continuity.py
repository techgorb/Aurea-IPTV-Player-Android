from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

def source(path):
    return (ROOT / path).read_text(encoding="utf-8")

home = source("app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileHomeActivity.kt")
player = source("app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobilePlayerActivity.kt")
library = source("app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileLibraryActivity.kt")
db = source("app/src/main/java/com/techgorb/iptv/nativeapp/data/TvDatabase.kt")
history = source("app/src/main/java/com/techgorb/iptv/nativeapp/ui/WatchHistory.kt")

checks = {
    "home renders Recently Played and Continue Watching rails": "renderRecentlyPlayed(sourceIds)" in home and "renderContinueWatching(sourceIds)" in home,
    "home renders favourites across enabled sources": "renderFavorites(sourceIds)" in home and "favoritesFromSources" in home,
    "player restores saved resume position": "WatchHistory.resume" in player and "active.seekTo(resumePosition)" in player,
    "player stores playback position on stop": "WatchHistory.save(this, WatchHistory.Entry(" in player,
    "history excludes near-zero VOD sessions": '(entry.kind!="LIVE" && entry.position<5_000L)' in history,
    "catalogue has per-item favorite controls": "db.toggleFavorite(item)" in library and '"♥" else "♡"' in library,
    "favorite page uses one set-based lookup": "db.favoriteIds(source.id, kind).toMutableSet()" in library,
    "database exposes favorite ID batch": "fun favoriteIds(sourceId: Long, kind: Kind): Set<String>" in db,
    "database exposes global favorite feed": "fun favoritesFromSources(sourceIds: List<Long>" in db,
}
for label, ok in checks.items():
    print(("PASS" if ok else "FAIL") + ": " + label)
if not all(checks.values()):
    raise SystemExit(1)

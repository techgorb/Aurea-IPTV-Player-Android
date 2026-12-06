#!/usr/bin/env python3
"""Ensure persisted offline metadata is not silently hidden when storage is unavailable."""
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"
store = (SRC / "data/OfflineContentStore.kt").read_text()
cache = (SRC / "data/OfflineMediaCache.kt").read_text()
home = (SRC / "ui/MobileHomeActivity.kt").read_text()
downloads = (SRC / "ui/DownloadsActivity.kt").read_text()
checks = {
    "cache index inspection has a strict exception-propagating byte counter": "fun cachedBytesStrict(context: Context, cacheId: String): Long" in cache,
    "best-effort progress counter remains separate from strict integrity check": "runCatching { cachedBytesStrict(context, cacheId) }.getOrDefault(0L)" in cache,
    "offline storage verification distinguishes available, missing and unreadable": all(x in store for x in ("enum class StorageState", "AVAILABLE", "MISSING", "UNREADABLE")),
    "persisted index rows can be read without filtering by physical storage": "fun indexedRecords(context: Context): List<OfflineRecord>" in store and "mapNotNull { it.record }" in store,
    "unavailable index rows remain accessible for diagnosis": "fun unavailableRecords(context: Context): List<OfflineRecord>" in store,
    "normal playable records still require verified storage": "storageState(context, it) == StorageState.AVAILABLE" in store,
    "cache read failures are logged, not silently treated as an empty index": "OFFLINE_STORAGE_CHECK_FAILED" in store,
    "Home surfaces an offline-storage warning when saved items are not verifiable": "Offline downloads need attention" in home and "unavailableRecords(this)" in home,
    "Downloads shows unavailable titles and differentiates missing vs unreadable storage": all(x in downloads for x in ("NEEDS ATTENTION", "Offline bytes missing", "Storage check failed", "saved entry retained")),
}
for label, ok in checks.items():
    print(("PASS" if ok else "FAIL") + ": " + label)
if not all(checks.values()):
    raise SystemExit("offline-library-visibility regression failed")
print(f"PASS: {len(checks)} offline-library visibility contracts")

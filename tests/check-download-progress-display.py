#!/usr/bin/env python3
"""Regression contract for visible, durable offline-download progress."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"
worker = (SRC / "data/OfflineDownloadWorker.kt").read_text()
manager = (SRC / "data/OfflineDownloadManager.kt").read_text()
store = (SRC / "data/OfflineDownloadProgressStore.kt").read_text()
queue = (SRC / "ui/DownloadsActivity.kt").read_text()
budget = (SRC / "data/OfflineStorageBudget.kt").read_text()
gradle = (ROOT / "app/build.gradle.kts").read_text()

checks = {
    "release identity is 0.10.86 / code 181": 'versionCode = 181' in gradle and 'versionName = "0.10.86"' in gradle,
    "progress mirror stores bytes, total, format and timestamp": all(x in store for x in ("downloadedBytes", "totalBytes", "format", "updatedAtMs")),
    "progress mirror supports update/read/clear": all(x in store for x in ("fun update(", "fun read(", "fun clear(")),
    "worker persists progress for both WorkManager and local UI": "OfflineDownloadProgressStore.update" in worker and "setProgress(workDataOf" in worker,
    "progress publishing is throttled": "shouldPublishProgress" in worker and "900L" in worker and "16L * 1024L * 1024L" in worker,
    "progress notification displays bytes, total and percentage": all(x in worker for x in ("formatBytes(downloaded)", "formatBytes(total)", "$percent%")),
    "resume publishes actual partial-file byte count": "RESUME_PARTIAL" in worker and "retainedBytes, previousProgress?.totalBytes ?: 0L, \"progressive\"" in worker,
    "known content length is published before transfer": "OfflineDownloadProgressStore.update(applicationContext, sourceId, kind, itemUid" in worker and "probe.contentLength" in worker,
    "resumed downloads reserve remaining bytes rather than zero": "expectedAdditionalBytes=$expectedProgressiveBytes" in worker and "if (useMedia3ForProgressive) (probe.contentLength - alreadyDownloadedBytes).coerceAtLeast(0L)" in worker,
    "downloads screen has independent 850ms refresh ticker": "postDelayed(this, 850L)" in queue and "refreshProgressViews()" in queue,
    "downloads screen updates existing cards without rebuilding on every progress event": "else {\n                    // WorkManager progress callbacks can be frequent" in queue and "refreshProgressViews()" in queue,
    "downloads screen displays byte totals and percent in text": "progressDetail(item, initial)" in queue and "of ${formatBytes(values.total)} downloaded" in queue and "${values.percent}%" in queue,
    "progress bar uses determinate/indeterminate state appropriately": "isIndeterminate = views.status == \"Downloading\" && values.total <= 0L" in queue,
    "progress UI can read the actual progressive staging-file length": '"$base.download.part"' in queue and "stableFileBase" in queue,
    "progress uses engine-specific byte source after fallback": '"media3_cache" -> saved?.downloadedBytes ?: workBytes' in queue and '"range_file" -> if (partial > 0L)' in queue,
    "queue metadata is committed before WorkManager enqueue": 'putString(tag, json.toString()).commit()' in manager and 'check(committed)' in manager,
    "cancel removes stale progress snapshot": "OfflineDownloadProgressStore.clear" in manager,
    "successful direct and Media3 downloads clear progress snapshot": worker.count("OfflineDownloadProgressStore.clear(applicationContext, sourceId, kind, itemUid)") >= 3,
}

failed = [name for name, ok in checks.items() if not ok]
for name, ok in checks.items():
    print(("PASS" if ok else "FAIL") + ": " + name)
if failed:
    raise SystemExit(f"{len(failed)} download-progress contract check(s) failed")
print(f"PASS: {len(checks)} download-progress display and durability contracts")

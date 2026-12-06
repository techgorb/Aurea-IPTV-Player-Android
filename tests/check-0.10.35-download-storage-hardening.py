#!/usr/bin/env python3
"""Source-level regressions for 0.10.68 download/storage/security hardening.

This is not a substitute for Android Kotlin compilation or real provider testing.
"""
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"

def read(path: str) -> str:
    return (SRC / path).read_text(encoding="utf-8")

gradle = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
worker = read("data/OfflineDownloadWorker.kt")
segmented = read("data/SegmentedMediaDownloader.kt")
network = read("provider/Network.kt")
store = read("data/OfflineContentStore.kt")
budget = read("data/OfflineStorageBudget.kt")
manager = read("data/OfflineDownloadManager.kt")
tmdb = read("data/TmdbSettings.kt")
settings = read("ui/MobileSettingsActivity.kt")

assert 'versionCode = 181' in gradle and 'versionName = "0.10.86"' in gradle

# The Windows batch build runs this PowerShell gate before Gradle; keep its release identity current.
phone_gate = (ROOT / 'scripts/check-phone-regressions.ps1').read_text()
assert r'versionCode\s*=\s*181' in phone_gate and r'0\.10\.86' in phone_gate

# Worker result, queue lifecycle, storage diagnostics and progress notification
# must satisfy the same contracts enforced by the Windows phone preflight.
assert 'return runDownload()' in worker and 'if (downloadLockAcquired) DOWNLOAD_MUTEX.unlock()' in worker
assert 'catch (cancel: CancellationException)' in worker and 'persistStoppedProgress()' in worker
assert 'override fun onStopped()' not in worker
assert 'HTTP_TRANSFER_STARTED' in worker and 'HTTP_TRANSFER_FAILED' in worker
assert 'STORAGE_VALIDATION_STARTED' in worker and 'STORAGE_VALIDATION_PASSED' in worker
assert 'STORAGE_BUDGET_VALIDATION_STARTED' in worker and 'STORAGE_BUDGET_VALIDATION_PASSED' in worker
assert 'notifyProgress(title, downloaded, safeTotal, safePercent, rate.bytesPerSecond, rate.etaSeconds)' in worker and 'setProgress(' in worker

# Redirect handling: progressive transfers re-enter through the original provider
# media URL so AUREA obtains a fresh 302 target; Network filters sensitive headers
# on the cross-origin hop. Segmented Media3 fallback uses the inspected safe headers.
assert 'downloadIntoCache(cacheId, plan, source.server, probe.effectiveHeaders' in worker
assert 'Network.downloadToFile(\n                            parsed.url, requestHeaders' in worker
assert 'Network.downloadToFile(\n                        probe.finalUrl, probe.effectiveHeaders' not in worker
assert 'downloadIntoCache(cacheId, plan, source.server, requestHeaders' not in worker
assert 'safeHeadersForRedirect' in network
assert 'safeCrossOriginHeaders' in segmented

# Storage: no unbounded parallel transfers; per-item and aggregate budgets,
# free-space reserve and mid-transfer stop conditions are wired.
assert 'DOWNLOAD_MUTEX.lock()' in worker and 'DOWNLOAD_MUTEX.unlock()' in worker
assert 'OfflineStorageBudget.checkBeforeStart' in worker
assert 'OfflineStorageBudget.checkDuringTransfer' in worker
assert 'MAX_TOTAL_OFFLINE_BYTES' in budget and 'MIN_FREE_SPACE_BYTES' in budget
assert 'Could not verify offline cache storage' in budget
assert '.setRequiresStorageNotLow(true)' in manager
assert 'OfflineMediaCache.get(app).cacheSpace' in budget and 'walkTopDown()' in budget
assert 'storageLimitError' in segmented and 'downloaderRef.get()?.cancel()' in segmented
assert 'MAX_DOWNLOAD_BYTES' in segmented and 'existingBytes + bytesDownloaded' not in segmented and 'if (bytesDownloaded > MAX_DOWNLOAD_BYTES)' in segmented

# Offline catalogue corruption must not be converted into an empty index and
# silently persisted. Rows are parsed independently and a backup is committed.
assert 'BACKUP_KEY = "records_backup"' in store
assert 'if (current == null && backup == null) return IndexSnapshot("[]", emptyList(), false)' in store
assert 'val recovered = backup?.let' in store
assert 'private fun parseRecord' in store and 'IndexEntry(val raw: Any' in store
assert 'mutationBlocked=true' in store
assert 'if (!prefs.edit().putString(BACKUP_KEY, previousJson).commit())' in store
assert 'if (!prefs.edit().putString(KEY, nextJson).commit())' in store
assert 'getOrDefault(emptyList())' not in store
assert 'record.id.isNotBlank() && old.id.isNotBlank() && old.id == record.id' in store

# Safe finalization should not delete the prior target before the replacement is moved.
assert 'Files.move(staging.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)' in network
assert 'if (target.exists() && !target.delete())' not in network
assert 'providerErrorText' in network and 'providerErrorText' in segmented

# TMDB settings use commit + decrypt/read-back and the UI does not report success blindly.
assert 'fun saveApiKey(context: Context, value: String): Boolean' in tmdb
assert '.commit()' in tmdb and 'apiKey(context) == clean' in tmdb
assert 'prefs.getBoolean(ENABLED, !enabled) == enabled' in tmdb
assert 'keySaved && (!key.isBlank() || TmdbSettings.setEnabled' in settings
assert 'withContext(Dispatchers.IO)' in settings and 'TMDB API key could not be saved' in settings

# Unused/incomplete cancellation overload removed; WorkInfo-based cancellation remains complete.
assert 'fun cancel(context: Context, item: MediaEntry)' not in manager
assert 'fun cancel(context: Context, work: WorkInfo)' in manager
assert 'bytesReported' not in segmented

print("PASS: 0.10.68 source regressions — redirected credentials, serialized transfer, aggregate/free-space budget, per-item size ceiling, cache abort on quota, recoverable offline index, safe file replacement, API error-body sniffing, verified TMDB key persistence and redundant cancel cleanup.")
print("NOT VERIFIED: Android Gradle compilation/APK, real HLS/DASH/SmoothStreaming/progressive provider transfers, device storage behaviour or Samsung S25 UI rendering.")

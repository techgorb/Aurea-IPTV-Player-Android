from pathlib import Path
root=Path(__file__).resolve().parents[1]
repo=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/data/CatalogRepository.kt').read_text()
refresh=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/data/SourceRefreshWorker.kt').read_text()
assert 'sourceScanLocks = java.util.concurrent.ConcurrentHashMap<Long, Mutex>()' in repo
assert 'sourceScanLocks.computeIfAbsent(source.id) { Mutex() }.withLock' in repo
assert 'stalkerDiscoveryLocks.computeIfAbsent(source.id) { Mutex() }.withLock' in repo
# Scheduled refresh was moved from an Activity-owned Job map to unique OS-managed
# WorkManager work; verify serialization and replacement rather than obsolete UI jobs.
assert 'enqueueUniquePeriodicWork(unique(sourceId),ExistingPeriodicWorkPolicy.UPDATE,request)' in refresh
assert 'cancelUniqueWork(unique(sourceId))' in refresh
assert 'setRequiredNetworkType(NetworkType.CONNECTED)' in refresh
print('PASS: per-source scan serialization and unique network-constrained WorkManager refresh')

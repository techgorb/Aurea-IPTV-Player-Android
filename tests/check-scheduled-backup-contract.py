from pathlib import Path

root = Path(__file__).resolve().parents[1]
worker = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/data/ScheduledBackupWorker.kt").read_text()
policy = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/data/ScheduledBackupPolicy.kt").read_text()
ui = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileBackupActivity.kt").read_text()
gradle = (root / "app/build.gradle.kts").read_text()

assert "ActivityResultContracts.OpenDocumentTree()" in ui
assert "takePersistableUriPermission" in ui
assert "ScheduledBackupWorker.configure" in ui and "ScheduledBackupWorker.disable" in ui
assert all(x in worker for x in ["PeriodicWorkRequestBuilder", "enqueueUniquePeriodicWork", "ExistingPeriodicWorkPolicy.UPDATE"])
assert "FullBackupManager.Mode.DEVICE_ONLY" in worker
assert "DocumentFile.fromTreeUri" in worker and "createDirectory(BACKUP_SUBFOLDER)" in worker
assert "ScheduledBackupPolicy.filesToDelete" in worker
assert ".partial" in worker and "partial.renameTo(finalName)" in worker and 'createFile("application/octet-stream", finalName)' in worker
assert "KEY_RETENTION" in worker and "KEY_LAST_SUCCESS" in worker
assert "intervalDays(\"monthly\") == 30L" in (root / "tests/ScheduledBackupPolicyTest.kt").read_text()
assert 'androidx.documentfile:documentfile:1.0.1' in gradle
assert "Portable encrypted backup" in ui and "Scheduled device-secured backups" in ui
print("PASS: scheduled SAF backup folder grant, daily/weekly/30-day periodic worker, device-only encryption, retention isolation, and manual portable backup remain separate")

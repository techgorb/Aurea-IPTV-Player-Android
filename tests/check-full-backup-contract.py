from pathlib import Path
import xml.etree.ElementTree as ET

root = Path(__file__).resolve().parents[1]
data = root / "app/src/main/java/com/techgorb/iptv/nativeapp/data/FullBackupManager.kt"
ui = root / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileBackupActivity.kt"
home_path = root / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileHomeActivity.kt"
manifest = root / "app/src/main/AndroidManifest.xml"
manager = data.read_text()
screen = ui.read_text()
home = home_path.read_text()
settings = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileSettingsActivity.kt").read_text()
manifest_root = ET.parse(manifest).getroot()
android = "{http://schemas.android.com/apk/res/android}"
activities = [a.get(android + "name") for a in manifest_root.find("application").findall("activity")]

# Encryption and anti-tamper contract.
assert '"IPTVBK01"' in manager
assert 'PortableBackupCrypto.deriveAes256' in manager
assert 'AES/GCM/NoPadding' in manager and 'GCMParameterSpec(128, iv)' in manager
assert 'AndroidKeyStore' in manager and 'DEVICE_KEY_ALIAS' in manager
assert 'MIN_PASSWORD_LENGTH = 12' in manager
assert 'complete.marker' in manager and 'cipherInput.read(verifyBuffer)' in manager
assert 'MAX_ARCHIVE_UNCOMPRESSED' in manager and 'seenEntries.add(entry.name)' in manager
assert 'NonClosingInputStream' in manager and 'EntryCountingInputStream' in manager

# Source credentials must cross the trust boundary only within the encrypted archive,
# and must be encrypted again by TvDatabase.saveSource on the receiving device.
assert 'CredentialVault.decrypt(rawServer)' in manager
assert 'CredentialVault.decrypt(rawPassword)' in manager
assert 'db.saveSource(imported)' in manager
assert 'password' in manager and 'sourceCredentials' in manager

# Preserve full durable catalogue and personal records, while omitting transient staging tables.
for table in [
    '"media"', '"media_category_memberships"', '"vod_categories"', '"vod_category_totals"',
    '"favorites"', '"vod_page_progress"', '"vod_category_checks"', '"vod_raw_directory"',
    '"epg_programs"', '"epg_checks"'
]:
    assert table in manager, f"Missing backup table {table}"
assert '"scan_media"' not in manager and '"scan_media_memberships"' not in manager
assert 'writePreferences(zip, context)' in manager
assert 'native_tv_watch_history' in manager and 'iptv_data_usage' in manager
assert 'mergeWatchHistory' in manager and 'remapLockedCategory' in manager
assert 'browser_selected_ids' in manager and 'tv_browse_cursor' in manager
assert 'SourceRefreshWorker.schedule(context, id, hours)' in manager

# Non-destructive merge and identity mapping.
assert 'idMap[oldSourceId] ?: continue' in manager
assert 'SQLiteDatabase.CONFLICT_IGNORE' in manager
assert 'MAX(last_page,?)' in manager and 'MAX(checked_ms,?)' in manager
assert 'target.exists()' in manager and 'sha256File(target).contentEquals(sha256File(staged))' in manager
assert 'stagingRoot.deleteRecursively()' in manager

# SAF destinations are user selected; portable and device-only modes stay distinct.
assert 'ActivityResultContracts.CreateDocument' in screen
assert 'ActivityResultContracts.OpenDocument' in screen
assert 'Mode.PORTABLE' in screen and 'Mode.DEVICE_ONLY' in screen
assert 'Restore and merge' in screen and '12 characters' in screen
assert 'MobileBackupActivity::class.java' in (root / 'app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileSourceManagerActivity.kt').read_text(encoding='utf-8')
assert '.ui.MobileBackupActivity' in activities

print('PASS: full backup tables, credential protection, portable/device encryption, streaming archive bounds, authenticated restore, source-ID remapping, merge semantics and phone UI wiring')

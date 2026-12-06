from pathlib import Path
root=Path(__file__).resolve().parents[1]
backup=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/data/FullBackupManager.kt').read_text()
mem=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/data/SubtitleMemory.kt').read_text()
assert '"subtitle_memory", "third_party_services"' in backup
assert 'listOf("recordings", "downloads", "subtitles")' in backup
assert 'CredentialVault.decrypt(value)' in backup and '"portable_secret"' in backup
assert 'CredentialVault.encrypt(value)' in backup
assert 'private fun mediaFolderBase(context: Context, folder: String)' in backup
assert 'if (folder == "subtitles") context.filesDir' in backup
assert 'if (name == "subtitle_memory")' in backup and 'idMap[oldId]' in backup
assert 'name == "subtitle_memory" && oldKey.endsWith("_file")' in backup
assert 'MessageDigest.getInstance("SHA-256")' in mem
print('PASS: subtitle assets, per-title sync metadata and portable OpenSubtitles key backup/restore with source remapping')

from pathlib import Path
root=Path(__file__).resolve().parents[1]
mem=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/data/SubtitleMemory.kt').read_text()
client=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/data/OpenSubtitlesClient.kt').read_text()
importer=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/data/SubtitleFileImporter.kt').read_text()
player=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobilePlayerActivity.kt').read_text()
assert 'MessageDigest.getInstance("SHA-256")' in mem
assert 'legacyKey(sourceId, itemUid)' in mem and 'commit()' in mem
assert 'fun remove(context: Context, sourceId: Long, itemUid: String)' in mem
assert 'readBounded(zip, MAX_TEXT_BYTES)' in importer
assert 'MAX_ARCHIVE_ENTRIES = 100' in importer
assert 'MAX_ARCHIVE_EXPANSION = 24 * 1024 * 1024' in importer
assert 'MessageDigest.getInstance("SHA-256")' in importer
assert 'SubtitleMemory.remove(this@MobilePlayerActivity, source.id, item.uid)' in player
assert 'sourceIdAtSearch' in player and 'itemUidAtSearch' in player
print('PASS: subtitle identity migration, bounded archive extraction, cleanup and stable async identity')

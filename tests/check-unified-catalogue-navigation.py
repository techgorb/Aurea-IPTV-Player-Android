from pathlib import Path
import xml.etree.ElementTree as ET
root=Path(__file__).resolve().parents[1]
manifest=ET.parse(root/'app/src/main/AndroidManifest.xml').getroot()
android='{http://schemas.android.com/apk/res/android}'
activities=[a.get(android+'name') for a in manifest.find('application').findall('activity')]
assert '.ui.MobileAllLibraryActivity' in activities
home=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileHomeActivity.kt').read_text()
alllib=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileAllLibraryActivity.kt').read_text()
nav=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileNavigation.kt').read_text()
db=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/data/TvDatabase.kt').read_text()
assert 'MobileAllLibraryActivity::class.java' in nav and 'Kind.MOVIE.name' in nav and 'Kind.SERIES.name' in nav
assert 'db.mediaFromSources(ids, kind' in alllib and 'selectedSourceId' in alllib
assert 'VodSort.EARLIER_LOADED' in alllib, 'new provider imports must not shift the All-sources OFFSET window'
assert 'sourceTabs' in alllib and 'All sources' in alllib
assert 'm.source_id IN ($placeholders)' in db and 'ftsExpression(search)' in db
assert all(tab in nav for tab in ['"Home"', '"Live"', '"Movies"', '"Series"', '"Settings"'])
for screen in ['MobileHomeActivity.kt','MobileLibraryActivity.kt','MobileLiveActivity.kt','MobileAllLibraryActivity.kt']:
    source=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui'/screen).read_text()
    assert 'MobileNavigation.create' in source, screen
for a in manifest.find('application').findall('activity'):
    name=a.get(android+'name','')
    if name.startswith('.ui.Mobile') and name != '.ui.MobilePlayerActivity':
        assert android+'screenOrientation' not in a.attrib, name
print('PASS: unified all-source browsing, source filter, persistent phone navigation and resizable phone activities')

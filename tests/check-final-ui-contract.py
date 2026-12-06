"""Source/resource safety checks only, not Gradle compilation or emulator tests."""
from pathlib import Path
from xml.etree import ElementTree as ET
import re
root=Path(__file__).resolve().parents[1]
src=root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui'
res=root/'app/src/main/res'
views={f.name:f.read_text() for f in src.glob('*.kt')}
assert len(views)>=20
assert (root/'gradlew.bat').is_file() and (root/'gradle/wrapper/gradle-wrapper.jar').is_file()
assert 'android.R.color.TRANSPARENT' not in '\n'.join(views.values())
assert 'setBackgroundColor(Color.TRANSPARENT);overScrollMode' in views['TvUi.kt']
assert 'fun action(' in views['AureaStyle.kt'] and 'R.drawable.tv_focus_list' in views['AureaStyle.kt']
assert 'focusedHistory' in views['HomeActivity.kt'] and 'lastHomeContentRail=target' in views['HomeActivity.kt']
assert 'if(delta<0 && index==0)focusHomeMenu()' in views['HomeActivity.kt']
assert 'restoreHomeFocus()' in views['HomeActivity.kt']
assert 'showCategories();return true' in views['BrowserActivity.kt']
assert 'if(kind==Kind.LIVE)showCategories() else showMenu()' not in views['BrowserActivity.kt'] and 'focusWatchdog' in views['BrowserActivity.kt']
assert 'announcedTotal' in views['SeriesEpisodesActivity.kt'] and 'replaceAt(slot,row)' in views['SeriesEpisodesActivity.kt']
assert 'SourceRefreshWorker' in (src/'SourceManagerActivity.kt').read_text()
assert all(term in views['SettingsActivity.kt'] for term in ['Library & Sources','Playback & Guide','Appearance','Parental Controls','Advanced & Data'])
assert all(term in views['SourceActivity.kt'] for term in ['SourceType.STALKER','SourceType.XTREAM','SourceType.M3U'])
for x in res.rglob('*.xml'):ET.parse(x)
# Confirm local drawable references resolve; this catches the typo that broke RC3.
drawables={x.stem for x in (res/'drawable').iterdir() if x.is_file()}
referenced=set()
for filename,content in views.items():
    for token in re.findall(r'(?<!android\.)\bR\.drawable\.(\w+)',content):
        if token not in drawables:
            referenced.add((filename,token))
assert not referenced, f'Unresolved app drawables: {referenced}'
# AndroidManifest declaration coverage for screens that can be launched by Intent.
manifest=(root/'app/src/main/AndroidManifest.xml').read_text()
for cls in ['HomeActivity','SourceActivity','SourceManagerActivity','BrowserActivity','VodDetailsActivity','SeriesEpisodesActivity','PlayerActivity','SettingsActivity','EpgGuideActivity','ParentalCategoryManagerActivity']:
    assert f'.{cls}' in manifest, f'Missing manifest Activity: {cls}'
print(f'PASS final UI resource/navigation preflight: {len(views)} Kotlin UI files, {len(drawables)} drawables, XML and manifest links')
print('NOTE this does not check Kotlin type resolution, APK build, rendering or TV remote behavior')

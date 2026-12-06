#!/usr/bin/env python3
"""Regression guard for Aurea design milestone; not a replacement for Gradle."""
from pathlib import Path
import xml.etree.ElementTree as ET
import re
import hashlib
root=Path(__file__).resolve().parents[1]
ui=root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui'
xml_files=list((root/'app/src/main/res').rglob('*.xml'))+[root/'app/src/main/AndroidManifest.xml']
for path in xml_files: ET.parse(path)
assert len(xml_files)>=10
assert (root/'BUILD-AUREA-WINDOWS.bat').read_text().lower().count('pause')>=2
home=(ui/'HomeActivity.kt').read_text()
assert 'val navAdapter=NavigationRailAdapter' in home
assert 'R.drawable.tv_home_search' in home
assert 'quickButtons.firstOrNull()?.requestFocus()' in home
assert 'if(event.keyCode==KeyEvent.KEYCODE_DPAD_RIGHT)' in home or 'event.keyCode==KeyEvent.KEYCODE_DPAD_RIGHT' in home
assert 'openSection(sections[index])' in home
assert '"CONTINUE WATCHING"' in home
source=(ui/'SourceActivity.kt').read_text()
assert 'v.nextFocusDownId=order.getOrNull(i+1)?.id ?: v.id' in source
assert 'STALKER PORTAL\\nURL + registered MAC' in source
assert 'sourceSummary' in home
assert 'val navItems=listOf(' in home
assert 'versionName = "3.0.0-aurea-phase1-rc1"' in (root/'app/build.gradle.kts').read_text()
assert 'android:label="Aurea TV"' in (root/'app/src/main/AndroidManifest.xml').read_text()
for key in ['tv_home_search','tv_home_live','tv_home_movies','tv_home_series','tv_home_favorite','tv_home_playlists','tv_source_tab']:
    assert (root/f'app/src/main/res/drawable/{key}.xml').exists()
print(f'PASS Aurea Phase 1: {len(xml_files)} XML resources; navigation, source focus, theme and build script guards')

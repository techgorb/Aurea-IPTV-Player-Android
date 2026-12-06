#!/usr/bin/env python3
"""Offline release packaging checks; Android build must still run separately."""
from pathlib import Path
import re, xml.etree.ElementTree as ET
root=Path(__file__).resolve().parents[1]
src=root/'app/src/main/java/com/techgorb/iptv/nativeapp'
manifest=ET.parse(root/'app/src/main/AndroidManifest.xml').getroot()
ns='{http://schemas.android.com/apk/res/android}'
features=manifest.findall('uses-feature')
assert any(e.get(ns+'name')=='android.software.leanback' and e.get(ns+'required')=='false' for e in features)
assert any(e.get(ns+'name')=='android.hardware.touchscreen' and e.get(ns+'required')=='false' for e in features)
launcher=[e for e in manifest.findall('.//activity') if e.get(ns+'name')=='.ui.MobileHomeActivity']
assert len(launcher)==1 and launcher[0].get(ns+'exported')=='true'
assert any(c.get(ns+'name')=='android.intent.category.LAUNCHER' for c in launcher[0].findall('.//category'))
assert any(c.get(ns+'name')=='android.intent.category.LEANBACK_LAUNCHER' for c in launcher[0].findall('.//category'))
settings=(root/'app/build.gradle.kts').read_text()
assert 'applicationId = "com.techgorb.iptvplayer.native"' in settings
assert int(re.search(r'versionCode = (\d+)',settings).group(1))>=109
browser=(src/'ui/BrowserActivity.kt').read_text()
player=(src/'ui/PlayerActivity.kt').read_text()
source=(src/'ui/SourceActivity.kt').read_text()
db=(src/'data/TvDatabase.kt').read_text()
assert '"iptv_native.db", null, 21' in db and 'oldVersion < 21' in db
assert 'media_category_memberships' in db and 'vod_raw_directory' in db
assert 'classifyVodCategory' in db
assert 'idx_media_browse' in db and 'COLLATE NOCASE' in db
assert 'TvFocusPolicy.lastLoadedRow' in browser and 'retryInterruptedPage()' in browser
assert 'rememberBrowsingPosition()' in browser
assert 'db.media(sourceId,Kind.LIVE' in player and 'withContext(Dispatchers.IO)' in player
assert 'installPlayerControls(parent)' in player and 'showControlBar()' in player
assert 'MacAddress.normalize' in source
assert (root/'gradle/wrapper/gradle-wrapper.jar').stat().st_size>30_000
for file in (root/'app/src/main/res/drawable').glob('*.xml'):ET.parse(file)
print('PASS: phone launcher, touchscreen manifest, version upgrade, paging, focus, player and resources')
print('NOT VERIFIED: Gradle Android compilation, APK generation/install, phone runtime and Samsung S25 testing')

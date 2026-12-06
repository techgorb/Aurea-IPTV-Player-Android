from pathlib import Path
import xml.etree.ElementTree as ET
root=Path(__file__).resolve().parents[1]
app=root/'app/src/main'
manifest=ET.parse(app/'AndroidManifest.xml')
ns='{http://schemas.android.com/apk/res/android}'
assert manifest.find('.//uses-feature[@'+ns+'name="android.software.leanback"]').get(ns+'required') == 'false'
touchscreen = [f for f in manifest.findall('.//uses-feature') if f.get(ns+'name') == 'android.hardware.touchscreen' and f.get(ns+'required') == 'false']
assert len(touchscreen) == 1
assert manifest.find('.//activity[@'+ns+'name=".ui.MobileHomeActivity"]') is not None
mobile_launcher = manifest.find('.//activity[@'+ns+'name=".ui.MobileHomeActivity"]')
assert mobile_launcher is not None and mobile_launcher.find('.//category[@'+ns+'name="android.intent.category.LAUNCHER"]') is not None
assert mobile_launcher.find('.//category[@'+ns+'name="android.intent.category.LEANBACK_LAUNCHER"]') is not None
ET.parse(app/'res/drawable/tv_focus.xml')
styles=ET.parse(app/'res/values/styles.xml')
source=(app/'java/com/techgorb/iptv/nativeapp/ui/SourceActivity.kt').read_text()
assert 'orderedTypes = listOf(SourceType.STALKER,SourceType.XTREAM,SourceType.M3U)' in source
assert 'add(mac);add(copy)' in source and 'add(scan);add(save)' in source
assert 'v.nextFocusDownId=order.getOrNull(i+1)?.id' in source
ui=(app/'java/com/techgorb/iptv/nativeapp/ui/TvUi.kt').read_text()
assert 'onFocusChangeListener' not in ui
assert 'setBackgroundResource(R.drawable.tv_focus_list)' in ui
assert (app/'res/drawable/tv_focus.xml').exists()
assert 'OnChildAttachStateChangeListener' in ui
browser=(app/'java/com/techgorb/iptv/nativeapp/ui/BrowserActivity.kt').read_text()
assert 'GridLayoutManager' in browser and 'focusCurrentCategory()' in browser
assert 'withContext(Dispatchers.IO)' in browser
player=(app/'java/com/techgorb/iptv/nativeapp/ui/PlayerActivity.kt').read_text()
assert 'ExoPlayer' in player and 'player.setMediaItem(' in player
assert 'player.release()' in player and 'requestGeneration' in player
repo=(app/'java/com/techgorb/iptv/nativeapp/data/CatalogRepository.kt').read_text()
assert 'db.commitScan(session' in repo and 'db.abortScan(session)' in repo
assert 'com.facebook.react' not in '\n'.join(p.read_text() for p in (app/'java').rglob('*.kt'))
print('PASS: legacy TV UI structure + phone-only launcher/feature checks; XML resources parsed')

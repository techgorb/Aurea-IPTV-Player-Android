from pathlib import Path
import xml.etree.ElementTree as ET
root=Path(__file__).resolve().parents[1]
app=root/'app/src/main'
manifest=ET.parse(app/'AndroidManifest.xml')
ns='{http://schemas.android.com/apk/res/android}'
features={f.get(ns+'name') for f in manifest.findall('.//uses-feature')}
assert 'android.software.leanback' not in features, 'phone-only app: no Android TV feature'
mobile_launcher = manifest.find('.//activity[@'+ns+'name=".ui.MobileHomeActivity"]')
assert mobile_launcher is not None and mobile_launcher.find('.//category[@'+ns+'name="android.intent.category.LAUNCHER"]') is not None
assert mobile_launcher.find('.//category[@'+ns+'name="android.intent.category.LEANBACK_LAUNCHER"]') is None
assert manifest.find('application').get(ns+'banner') is None
for f in (app/'res').rglob('*.xml'): ET.parse(f)
ui=app/'java/com/techgorb/iptv/nativeapp/ui'
for legacy in ('HomeActivity','BrowserActivity','PlayerActivity','SourceActivity','TvUi','TvFocus'):
    assert not (ui/f'{legacy}.kt').exists(), legacy
source=(ui/'MobileSourceActivity.kt').read_text()
assert 'MacAddress.normalize' in source
player=(ui/'MobilePlayerActivity.kt').read_text()
assert 'ExoPlayer' in player
repo=(app/'java/com/techgorb/iptv/nativeapp/data/CatalogRepository.kt').read_text()
assert 'db.commitScan(session' in repo and 'db.abortScan(session)' in repo
assert 'com.facebook.react' not in '\n'.join(p.read_text() for p in (app/'java').rglob('*.kt'))
print('PASS: phone-only launcher/manifest, no TV screens, XML resources parsed')

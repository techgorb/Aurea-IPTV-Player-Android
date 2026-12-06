from pathlib import Path
root = Path(__file__).resolve().parents[1]
base = root / 'app/src/main/java/com/techgorb/iptv/nativeapp'
checks = {
    'Application lifecycle callback set is complete': 'override fun onActivityDestroyed(a: Activity) = Unit' in (base/'security/LockGateApplication.kt').read_text(),
    'Library heading uses Activity context': 'MobileUi.dp(this@MobileLibraryActivity, 12)' in (base/'ui/MobileLibraryActivity.kt').read_text(),
    'Library scroll callback reads non-null Activity adapter': 'this@MobileLibraryActivity.adapter.itemCount' in (base/'ui/MobileLibraryActivity.kt').read_text(),
    'Live scroll callback reads non-null Activity adapter': 'this@MobileLiveActivity.adapter.itemCount' in (base/'ui/MobileLiveActivity.kt').read_text(),
    'Live screen imports XMLTV importer': 'import com.techgorb.iptv.nativeapp.provider.XmltvImporter' in (base/'ui/MobileLiveActivity.kt').read_text(),
    'Series screen uses Activity context in layout params': 'MobileUi.dp(this@MobileSeriesActivity,8)' in (base/'ui/MobileSeriesActivity.kt').read_text(),
    'Source screen uses Activity context in layout params': 'MobileUi.dp(this@MobileSourceActivity, 8)' in (base/'ui/MobileSourceActivity.kt').read_text(),
}
usage = (base/'ui/MobileUsageActivity.kt').read_text()
checks['Usage screen layout-param dimensions use Activity context'] = all(
    f'MobileUi.dp(this@MobileUsageActivity, {n})' in usage for n in (20, 48, 8, 5, 15)
)
for label, ok in checks.items():
    print(('PASS' if ok else 'FAIL') + ': ' + label)
if not all(checks.values()):
    raise SystemExit(1)

from pathlib import Path
import xml.etree.ElementTree as ET
root = Path(__file__).resolve().parents[1]
ui = root / 'app/src/main/java/com/techgorb/iptv/nativeapp/ui'
manifest = ET.parse(root / 'app/src/main/AndroidManifest.xml').getroot()
android = '{http://schemas.android.com/apk/res/android}'
app = manifest.find('application')
assert app.get(android+'icon') == '@mipmap/ic_launcher'
assert app.get(android+'roundIcon') == '@mipmap/ic_launcher_round'
for path in [
    root/'app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml',
    root/'app/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml',
    root/'app/src/main/res/drawable/ic_launcher_foreground.xml',
    root/'app/src/main/res/values/colors.xml',
]: ET.parse(path)
for density in ['mdpi','hdpi','xhdpi','xxhdpi','xxxhdpi']:
    assert (root/f'app/src/main/res/mipmap-{density}/ic_launcher.png').is_file()
    assert (root/f'app/src/main/res/mipmap-{density}/ic_launcher_round.png').is_file()

dropdown=(ui/'MobileDropdown.kt').read_text()
nav=(ui/'MobileNavigation.kt').read_text()
home=(ui/'MobileHomeActivity.kt').read_text()
source=(ui/'MobileSourceActivity.kt').read_text()
usage=(ui/'MobileUsageActivity.kt').read_text()
backup=(ui/'MobileBackupActivity.kt').read_text()
security=(ui/'MobileSecurityActivity.kt').read_text()
player=(ui/'MobilePlayerActivity.kt').read_text()
settings=(ui/'MobileSettingsActivity.kt').read_text()
alllib=(ui/'MobileAllLibraryActivity.kt').read_text()
assert 'showAboveAnchor: Boolean = false' in dropdown and 'anchor.getLocationOnScreen(anchorLocation)' in dropdown and 'coerceIn(minLeft, maxLeft)' in dropdown and 'availablePopupHeight' in dropdown
assert 'showAboveAnchor: Boolean = false' in dropdown and 'showAsDropDown(anchor' in dropdown and 'Choose Live TV source' not in nav and 'MobileLiveActivity::class.java' in nav and 'AlertDialog' not in nav
assert 'homeRailScrollPositions[title] = scrollX' in home and 'rail.scrollTo(homeRailScrollPositions[title] ?: 0, 0)' in home
assert 'chooseSourceAndOpen' not in home and 'AlertDialog' not in home and 'Settings & API keys' not in home
assert 'Spinner' not in source and 'showSourceTypeMenu' in source and 'showM3uModeMenu' in source
assert 'Spinner' not in usage and 'MobileDropdown.show' in usage
assert 'chooseBackupFrequency(anchor: View)' in backup and 'chooseBackupRetention(anchor: View)' in backup
assert 'MobileDropdown.show' in security and '‹  Back' in security
assert 'PlaybackParameters(savedSpeed)' in player and 'putFloat("playback_speed", speed)' in player and 'tile("Speed"' not in player
assert 'val anySubtitleSelected = providerTracks.any' in player and '!anySubtitleSelected' in player and 'setSubtitleTrack(null)' in player
assert 'parameters.overrides.containsKey(group.mediaTrackGroup)' in player
assert 'Enable TMDB metadata lookups' in settings and 'encrypted in Android app storage' in settings and 'TMDB-only titles are never added to playback lists' in settings
assert 'searchStalkerVod(src, kind, searchTerm, maxPages = 250)' in alllib
build=(root/'app/build.gradle.kts').read_text()
assert 'versionCode = 181' in build and 'versionName = "0.10.86"' in build
print('PASS: 0.10.19 adaptive launcher assets, shared dropdown bounds, consistent phone selectors, settings, navigation and player controls')

from pathlib import Path
root = Path(__file__).resolve().parents[1]
player = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobilePlayerActivity.kt").read_text()
settings = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileSettingsActivity.kt").read_text()
subs = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/data/OpenSubtitlesClient.kt").read_text()
assert 'playerChrome.aspectButton' in player and 'onAspectRatio = { showAspectRatioMenu() }' in player and 'showAspectRatioMenu()' in player
vlc = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/VlcFallbackActivity.kt").read_text()
sheet = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/PlayerActionSheet.kt").read_text()
assert 'PlayerPanelChoice("OpenSubtitles"' in player and 'PlayerActionSheet.Item("OpenSubtitles"' in vlc
assert 'playerActionSheet.show(title, detail)' in player and 'playerActionSheet.show(title, subtitle)' in vlc and 'showSharedPlayerSheet' in player
assert 'override fun addItems(items: List<Item>)' not in sheet and 'class PlayerActionSheet' in sheet
assert 'PopupMenu(' not in player and 'PopupMenu(' not in vlc
assert 'MobileNavigation.create(this, "Settings")' in settings
for activity in ("MobileSourceManagerActivity", "MobileUsageActivity", "MobileBackupActivity", "MobileSecurityActivity"):
    assert f'Intent(this, {activity}::class.java)' in settings, activity
assert 'private val apiHttp' in subs and '.followRedirects(false)' in subs
assert 'private val fileHttp' in subs and '.followSslRedirects(false)' in subs
assert 'apiHttp.newCall(request)' in subs and 'fileHttp.newCall(' in subs
print('PASS: VLC-style on-screen picture-size menu, complete settings hub navigation, and OpenSubtitles credential-safe redirect policy')

gradle = (root / "app/build.gradle.kts").read_text()
assert 'versionCode = 181' in gradle and 'versionName = "0.10.86"' in gradle
print('PASS: candidate build identity is 0.10.86 / code 181')

source_manager = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileSourceManagerActivity.kt").read_text()
assert all(x in source_manager for x in ('Reveal credentials', 'action("Edit")', 'action("Test")', 'action("Delete")'))
print('PASS: saved-source credential reveal, edit/test/delete management')

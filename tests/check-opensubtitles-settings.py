from pathlib import Path
import re
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"
client = (SRC / "data/OpenSubtitlesClient.kt").read_text()
player = (SRC / "ui/MobilePlayerActivity.kt").read_text()
player_sheet = (SRC / "ui/PlayerActionSheet.kt").read_text()
vlc = (SRC / "ui/VlcFallbackActivity.kt").read_text()
settings = (SRC / "ui/MobileSettingsActivity.kt").read_text()
ps_gate = (ROOT / "scripts/check-opensubtitles-settings.ps1").read_text()
gradle = (ROOT / "app/build.gradle.kts").read_text()
manifest = ET.parse(ROOT / "app/src/main/AndroidManifest.xml").getroot()
ANDROID = "{http://schemas.android.com/apk/res/android}"

assert "fun saveApiKey(context: Context, value: String): Boolean" in client
assert "CredentialVault.encrypt(normalized)" in client
assert "CredentialVault.encrypt(normalizedUser)" in client and "CredentialVault.encrypt(normalizedPass)" in client
assert 'private const val USER_AGENT = "PresyzIPTVPlayer v1.1"' in client
assert 'Request.Builder().url("$BASE/login")' in client and 'Authorization", "Bearer ${it.token}"' in client
assert "fun saveAndEnableApiKey(context: Context, value: String): Boolean" in client
assert "saveApiKey(context, normalized)" in client and "setEnabled(context, true)" in client
assert ".commit()" in client and "apiKey(context) == normalized" in client
assert "fun setEnabled(context: Context, enabled: Boolean): Boolean" in client
assert "if (enabled && !hasApiKey(context)) return false" in client
assert "IME_FLAG_NO_EXTRACT_UI" in player and "IME_FLAG_NO_FULLSCREEN" in player and "IME_ACTION_SEARCH" in player and "IME_ACTION_DONE" in player
assert "setOnEditorActionListener" in player and "searchButton.performClick()" in player and "showSharedPlayerSheet(\"OpenSubtitles\"" in player
assert "private fun showSubtitleApiKeyPanel()" in player
assert re.search(r"withContext\(Dispatchers\.IO\)\s*\{\s*OpenSubtitlesClient\.saveAndEnableApiKey\(this@MobilePlayerActivity, key\)", player)
assert "Dispatchers.IO" in player
assert "WindowInsetsCompat.Type.ime()" in player and "ViewCompat.setOnApplyWindowInsetsListener" in player
assert re.search(r"setOnEditorActionListener\s*\{[^}]*IME_ACTION_DONE[^}]*saveKey\(\)", player, re.S)
assert "installPlayerSheetImeInsets()" in player and "playerActionSheet.updateImeInset" in player
assert "playerActionSheet.updateImeInset" in player and "playerActionSheet.updateImeInset" in vlc
assert "fun updateImeInset(bottomInsetPx: Int)" in player_sheet
assert "Gravity.END or Gravity.BOTTOM" in player_sheet and "params.bottomMargin = bottomInsetPx" in player_sheet
assert "panel.addView(keyInput" in player and "IME_ACTION_DONE" in player
assert "SUBTITLE PROVIDER" in settings and "Enable OpenSubtitles" in settings
assert "OpenSubtitles API key" in settings and "Save API key" in settings and "Remove" in settings
assert "OpenSubtitles username" in settings and "OpenSubtitles password" in settings
assert "OpenSubtitlesClient.saveAccountCredentials" in settings and "OpenSubtitlesClient.testLogin" in settings
assert "try {" in settings and "OpenSubtitles login failed" in settings
assert "OpenSubtitlesClient.saveAndEnableApiKey" in settings and "Dispatchers.IO" in settings
assert "IME_FLAG_NO_EXTRACT_UI" in settings and "IME_FLAG_NO_FULLSCREEN" in settings
block = player[player.index("private fun showSubtitleSearchPanel()"):player.index("private fun closeSubtitleSearchPanel()") ]
assert block.count("panel.addView(searchButton") == 1, "duplicate searchButton attachment"
assert block.index("panel.addView(query") < block.index("panel.addView(language") < block.index("panel.addView(searchButton") < block.index("playerActionSheet.addCustom(resultsList"), "subtitle search sheet order changed"
assert "private fun showSubtitleApiKeyPanel()" in vlc
assert re.search(r"withContext\(Dispatchers\.IO\)\s*\{\s*OpenSubtitlesClient\.saveAndEnableApiKey\(this@VlcFallbackActivity, key\)", vlc)
assert "WindowInsetsCompat.Type.ime()" in vlc and "ViewCompat.setOnApplyWindowInsetsListener" in vlc
assert re.search(r"setOnEditorActionListener\s*\{[^}]*IME_ACTION_DONE[^}]*saveKey\(\)", vlc, re.S)
assert "installPlayerSheetImeInsets()" in vlc and "playerActionSheet.updateImeInset" in vlc
vlc_search_block = vlc[vlc.index("private fun showSubtitleSearchPanel()"):vlc.index("private fun activateDownloadedSubtitle(")]
assert vlc_search_block.count("body.addView(searchButton") == 1
vlc_activity = next(a for a in manifest.find("application").findall("activity") if a.get(ANDROID + "name") == ".ui.VlcFallbackActivity")
assert vlc_activity.get(ANDROID + "windowSoftInputMode") == "adjustResize"
assert re.search(r"withContext\(Dispatchers\.IO\)\s*\{\s*OpenSubtitlesClient\.saveAndEnableApiKey\(this@VlcFallbackActivity, key\)", vlc)
activity = next(a for a in manifest.find("application").findall("activity") if a.get(ANDROID + "name") == ".ui.MobilePlayerActivity")
assert activity.get(ANDROID + "windowSoftInputMode") == "adjustResize"
assert 'versionCode = 181' in gradle and 'versionName = "0.10.86"' in gradle
# The Windows stage-9 check must enforce the same off-main-thread save contract for both backends.
assert r"(?s)withContext\(Dispatchers\.IO\)\s*\{\s*OpenSubtitlesClient\.saveAndEnableApiKey\(this@VlcFallbackActivity, key\)" in ps_gate, "VLC Windows preflight must require key save inside Dispatchers.IO"
assert r"(?s)withContext\(Dispatchers\.IO\)\s*\{\s*OpenSubtitlesClient\.saveAndEnableApiKey\(this@MobilePlayerActivity, key\)" in ps_gate, "Media3 Windows preflight must require key save inside Dispatchers.IO"
assert "IME_ACTION_DONE" in ps_gate and "IME_FLAG_NO_EXTRACT_UI" in ps_gate and "IME_FLAG_NO_FULLSCREEN" in ps_gate
assert r"(?s)setOnEditorActionListener\s*\{.*?IME_ACTION_DONE.*?saveKey\(\)" in ps_gate
assert r"(?s)private fun showSharedPlayerSheet.*?installPlayerSheetImeInsets\(\)" in ps_gate
assert r"(?s)private fun showPlayerSheet.*?installPlayerSheetImeInsets\(\)" in ps_gate
assert "$clientSaveBlock" in ps_gate and r"$clientSaveBlock.Value -notmatch 'apiKey\(context\) == normalized'" in ps_gate
print("PASS: OpenSubtitles API key + encrypted account login, bearer-token download, actionable API errors, player/settings flow, compact IME and duplicate-view prevention")

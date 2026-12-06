from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
player = (ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobilePlayerActivity.kt").read_text(encoding="utf-8")
settings = (ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileSettingsActivity.kt").read_text(encoding="utf-8")
source_manager = (ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileSourceManagerActivity.kt").read_text(encoding="utf-8")
worker = (ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/data/SourceRefreshWorker.kt").read_text(encoding="utf-8")
gradle = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
workflow = (ROOT / ".github/workflows/android-phone-build.yml").read_text(encoding="utf-8")
preflight = (ROOT / "scripts/check-phone-regressions.ps1").read_text(encoding="utf-8")

# Subtitle search: details and metadata stay in a flexible row; one compact action
# sits at the trailing edge, with an accessible name and an explicit busy state.
subtitle_ui = player[player.index('val row = LinearLayout(this@MobilePlayerActivity).apply', player.index('private fun showSubtitleSearchPanel')):]
assert 'val resultDetails = LinearLayout(this@MobilePlayerActivity)' in subtitle_ui
assert 'MobileUi.button(this@MobilePlayerActivity, "↓")' in subtitle_ui
assert 'downloadButton.contentDescription = "Download subtitle:' in subtitle_ui
assert 'LinearLayout.LayoutParams(dp(44), dp(44))' in subtitle_ui
assert 'downloadButton.text = "…"' in subtitle_ui
assert 'downloadButton.text = "↓"' in subtitle_ui
assert 'row.addView(downloadButton, LinearLayout.LayoutParams(-1' not in subtitle_ui

# Samsung-style settings landing page with distinct categories and back navigation.
for phrase in (
    'createCategoryPage("Connections"',
    'createCategoryPage("Downloads & storage"',
    'createCategoryPage("Library & artwork"',
    'createCategoryPage("Subtitles"',
    'createCategoryPage("Playback"',
    'createCategoryPage("Security & privacy"',
    'addCategoryRow("⌁", "Connections"',
    'addCategoryRow("▶", "Playback"',
    'fun openCategory(host: LinearLayout)',
    'fun showHome()',
):
    assert phrase in settings, f"missing categorized settings UI: {phrase}"
assert settings.index('addCategoryRow("⌁"') < settings.index('page = library.second')

# Each saved source exposes manual refresh and a configurable periodic interval.
for phrase in (
    '↻  Refresh now',
    'Auto refresh · $intervalLabel',
    'fun chooseRefreshInterval(source: Source)',
    'intArrayOf(0, 6, 12, 24)',
    'fun refreshSourceNow(source: Source)',
    'repository.scan(source)',
    'SourceRefreshWorker.markSuccessfulRefresh',
    'Your previous library was retained.',
):
    assert phrase in source_manager, f"missing source refresh control: {phrase}"
for phrase in (
    'fun intervalHours(context:Context,sourceId:Long):Int',
    'fun lastSuccessfulRefresh(context:Context,sourceId:Long):Long',
    'fun markSuccessfulRefresh(context:Context,sourceId:Long)',
    'putLong("last_success_$sourceId"',
    'enqueueUniquePeriodicWork(unique(sourceId),ExistingPeriodicWorkPolicy.UPDATE,request)',
    'setRequiredNetworkType(NetworkType.CONNECTED)',
):
    assert phrase in worker, f"missing worker refresh contract: {phrase}"

assert 'versionCode = 181' in gradle and 'versionName = "0.10.86"' in gradle
assert 'check-0.10.68-mobile-settings-refresh-subtitle-ui.py' in workflow
assert 'check-0.10.68-mobile-settings-refresh-subtitle-ui.py' in preflight
# Do not merely check that this file exists: the Windows PowerShell gate must
# independently enforce the changed UI and worker contracts before Gradle.
for phrase in (
    'resultDetails = LinearLayout',
    'Download subtitle:',
    r'LinearLayout\.LayoutParams\(dp\(44\)',
    r'createCategoryPage\("Connections"',
    r'createCategoryPage\("Downloads & storage"',
    r'createCategoryPage\("Security & privacy"',
    'fun chooseRefreshInterval',
    'fun refreshSourceNow',
    r'ExistingPeriodicWorkPolicy\.UPDATE',
    r'NetworkType\.CONNECTED',
):
    assert phrase in preflight, f"Windows preflight must independently guard {phrase}"
print("PASS: compact subtitle result download action, categorized Samsung-style settings, and per-source manual/automatic refresh contracts")

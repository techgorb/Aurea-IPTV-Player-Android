#!/usr/bin/env python3
"""R4.13 native implementation/coverage guard based on the supplied Minimal Dark HTML prototype."""
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
MAIN = ROOT / "app/src/main"
UI = MAIN / "java/com/techgorb/iptv/nativeapp/ui"
DATA = MAIN / "java/com/techgorb/iptv/nativeapp/data"
def read(path: Path) -> str:
    if not path.is_file(): raise AssertionError(f"Missing required source: {path.relative_to(ROOT)}")
    return path.read_text(encoding="utf-8")
checks=[]
def check(name, ok): checks.append((name,bool(ok)))

source = read(UI / "MobileSourceActivity.kt")
source_model = read(DATA / "Models.kt")
check("First-run source onboarding begins with a native connection-type screen", "buildSourceTypeScreen()" in source and "Add your first source" in source and "typeDetailsShown" in source)
check("Stalker Portal, Xtream, remote M3U and local playlist choices are represented", all(x in source for x in ("Stalker Portal / MAG", "Xtream Codes", "M3U playlist", "Local playlist file")) and "import android.graphics.drawable.GradientDrawable" in source)
check("Local M3U choice uses Android document picker and persisted URI permission", "ActivityResultContracts.OpenDocument()" in source and "takePersistableUriPermission" in source and "launchLocalM3uPicker()" in source and "requestLocalM3uPicker" in source)
check("Provider details use the existing native Source data model, not demo-only fake fields", all(x in source_model for x in ("SourceType", "server: String", "username: String", "password: String", "mac: String")) and all(x not in source for x in ("Provider-issued device ID", "Provider-issued serial number", "Provider-issued signature")))
check("Source test/import is the actual CatalogRepository workflow rather than a simulated success", "CatalogRepository(db)" in source and "repository.scan(saved)" in source and "StalkerCatalogIndexWorker.schedule" in source)
check("Source form supports edit, save-only, save-and-import, retains failed new imports for retry and rolls back failed edits", all(x in source for x in ("saveOnly()", "saveAndScan()", "db.updateSource(originalSource)", "editing = source.copy(id = newlyCreatedSourceId)", "Retry catalogue import")) and "db.removeSource(newlyCreatedSourceId)" not in source)

# All demo-only HTML destinations are documented against actual native entry points.
prototype = read(ROOT / "docs/design/AUREA_Minimal_Dark_Orientation_Prototype.html")
implementation = read(ROOT / "docs/design/AUREA_Minimal_Dark_Native_Implementation.md")
spec = read(ROOT / "docs/design/AUREA_Minimal_Dark_Orientation_Spec.md")
ids = re.search(r"const screenRenderers\s*=\s*\{([^}]+)\}", prototype, re.S)
renderer_keys = re.findall(r"\b([A-Za-z][\w]*)\s*:", ids.group(1)) if ids else []
check("Every named prototype screen renderer is mapped to a native implementation", len(renderer_keys) == 27 and "Native screen mapping" in implementation and all(f"`{key}`" in implementation for key in renderer_keys) and all(x in implementation for x in ("MobileHomeActivity", "MobileSourceActivity", "MobileLiveActivity", "MobilePlayerActivity", "MobileSettingsActivity", "DownloadsActivity", "MobileSecurityActivity")))
check("Orientation/playback specification retains VOD portrait details and landscape full-screen behaviour", "VOD portrait" in spec and "VOD landscape" in spec and "rebind the video surface" in spec)
check("Live specification retains inline horizontal EPG rail and landscape translucent channel drawer", "horizontally scrolling EPG rail" in spec and "translucent" in spec and "left-side drawer" in spec)
check("HTML is not embedded in app assets or rendered through WebView", not re.search(r"android\.webkit\.WebView|\bWebView\s*\(", "\n".join(p.read_text(encoding="utf-8",errors="ignore") for p in (MAIN / "java").rglob("*.kt"))) and not any((MAIN / "assets").glob("*.html")) if (MAIN / "assets").exists() else True)

# Menus, sheets and platform dialogs all use the common design tokens.
mobile = read(UI / "MobileUi.kt")
dropdown = read(UI / "MobileDropdown.kt")
choice = read(UI / "MobileChoiceDialog.kt")
sheet = read(UI / "PlayerActionSheet.kt")
settings = read(UI / "MobileSettingsActivity.kt")
tv = read(UI / "TvUi.kt")
style = read(ROOT / "app/src/main/res/values/styles.xml")
check("Mobile dropdown/pop-up uses shared palette, selected state and bounded viewport sizing", all(x in dropdown for x in ("MobileUi.TEXT", "MobileUi.MUTED", "viewportWidth", "maxContentHeight", "0xF511151A", "0x5528313A")))
check("Single-choice settings dialogs use shared palette", all(x in choice for x in ("MobileUi.PANEL", "MobileUi.ACCENT", "MobileUi.STROKE")))
check("Audio/subtitle/player tools remain in a compact right-side sheet with the shared overlay token", "val width = minOf(dp(360)" in sheet and "Gravity.END or Gravity.CENTER_VERTICAL" in sheet and "MobileUi.PANEL_OVERLAY" in sheet and "const val PANEL_OVERLAY = 0xF511151A.toInt()" in mobile)
check("Native alert dialogs inherit the dark app dialog theme", "alertDialogTheme" in style and "@style/MobileAlertDialogTheme" in style and "MobilePlatformAlertDialogTheme" in style)
check("TV dialog, text entry, progress and choice panels use the shared surface helper", tv.count("background=surface(activity") >= 4 and "fun surface(context: Context" in tv)
check("Settings landing screen uses minimal single-column category rows while preserving six functional categories", "addCategoryRow(" in settings and all(x in settings for x in ("Connections", "Downloads & storage", "Library & artwork", "Subtitles", "Playback", "Security & privacy")))

# AUREA-only extras missing from the HTML demonstration are deliberately kept.
player = read(UI / "MobilePlayerActivity.kt")
nav = read(UI / "MobileNavigation.kt")
service = read(UI / "PlaybackKeepAliveService.kt")
open_subs = read(DATA / "OpenSubtitlesClient.kt")
tmdb = read(DATA / "TmdbClient.kt")
downloads = read(UI / "DownloadsActivity.kt")
check("Floating mini-player remains available for the existing playback runtime", "renderMiniPlayer()" in nav and "PlayerBackgroundRuntime" in nav)
check("Live/VOD background playback and media session service remain integrated", "BackgroundPlaybackPreferences" in service and "MediaLibraryService" in service)
check("OpenSubtitles API/account/search/download integration remains available", all(x in open_subs for x in ("apiKey", "saveAccountCredentials", "download")))
check("TMDB title lookup/matching and metadata client remain present", "TmdbClient" in player and "TmdbMatchPolicy" in tmdb)
check("Downloads retain speed and ETA presentation", "formatSpeed(values.speedBytesPerSecond)" in downloads and "formatDuration(values.etaSeconds)" in downloads)
check("Audio/subtitle controls remain compact and native", "PlayerActionSheet" in player and "showSubtitlePlayerSettings()" in player)

# Build policy: real compilation, unit tests, Lint and APK assembly remain mandatory.
builder = read(ROOT / "BUILD-IPTV-PLAYER-WINDOWS.bat")
release = read(ROOT / "scripts/build-phone-release.ps1")
app_gradle = read(ROOT / "app/build.gradle.kts")
check("R4.13 UI contract is wired into Windows stage [7/12]", "check-0.10.80-r4.13-minimal-dark-native-ui.ps1" in builder and builder.index("[7/12]") < builder.index("check-0.10.80-r4.13-minimal-dark-native-ui.ps1") < builder.index("[8/12]"))
ps_gate = read(ROOT / "tests/check-0.10.80-r4.13-minimal-dark-native-ui.ps1")
check("R4.13 PowerShell guard checks the exact current script name and has no stale version path",
      r"$builder -match 'check-0\.10\.80-r4\.13-minimal-dark-native-ui\.ps1'" in ps_gate and
      r"$builder -match 'check-0\.10\.84-r4\.13-minimal-dark-native-ui\.ps1'" not in ps_gate and
      "$builder.IndexOf('[7/12]') -lt $builder.IndexOf('check-0.10.80-r4.13-minimal-dark-native-ui.ps1')" in ps_gate and
      "$builder.IndexOf('check-0.10.80-r4.13-minimal-dark-native-ui.ps1') -lt $builder.IndexOf('[8/12]')" in ps_gate)
check("Release gate still requires Kotlin compile, unit tests, Lint and APK assembly", all(x in release for x in ("compileDebugKotlin", "testDebugUnitTest", "lintDebug", "assembleDebug")))
check("Lint is not silenced and no baseline is configured", "abortOnError = false" not in app_gradle and "abortOnError=false" not in app_gradle and "lint-baseline.xml" not in app_gradle and not (ROOT / "lint-baseline.xml").exists())
check("Version identity remains 0.10.86 / code 181", 'versionName = "0.10.86"' in app_gradle and "versionCode = 181" in app_gradle)

failed=[name for name,ok in checks if not ok]
for name,ok in checks: print(("PASS: " if ok else "FAIL: ")+name)
print(f"R4.13 Minimal Dark native UI contract: {len(checks)-len(failed)}/{len(checks)} passed")
if failed: sys.exit(1)

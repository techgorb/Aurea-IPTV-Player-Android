#!/usr/bin/env python3
"""Regression checks for 0.10.68 phone dialogs and local-source validation."""
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"
ANDROID = "{http://schemas.android.com/apk/res/android}"

styles = ET.parse(ROOT / "app/src/main/res/values/styles.xml").getroot()
style_map = {s.get("name"): s for s in styles.findall("style")}
mobile = style_map["MobileTheme"]
mobile_items = {item.get("name"): (item.text or "").strip() for item in mobile.findall("item")}
app_dialog = style_map["MobileAlertDialogTheme"]
app_items = {item.get("name"): (item.text or "").strip() for item in app_dialog.findall("item")}
platform_dialog = style_map["MobilePlatformAlertDialogTheme"]
platform_items = {item.get("name"): (item.text or "").strip() for item in platform_dialog.findall("item")}

def check(condition, message):
    if not condition:
        raise AssertionError(message)

check(mobile_items.get("alertDialogTheme") == "@style/MobileAlertDialogTheme",
      "MobileTheme must apply the custom AppCompat alert-dialog theme globally")
check(mobile_items.get("android:alertDialogTheme") == "@style/MobilePlatformAlertDialogTheme",
      "MobileTheme must theme platform alert dialogs too")
check(app_dialog.get("parent") == "ThemeOverlay.AppCompat.Dialog.Alert",
      "AppCompat dialogs must use the app's dark alert overlay")
check(app_items.get("android:windowBackground") == "@drawable/mobile_dialog_background",
      "AppCompat dialog surface must use the rounded mobile drawable")
check(app_items.get("colorBackgroundFloating") == "#11151A",
      "AppCompat floating dialog surface must use the approved AUREA midnight panel")
check(platform_items.get("android:windowBackground") == "@drawable/mobile_dialog_background",
      "Platform dialogs used by the phone must use the same surface")
check(style_map["TVTheme"].find("item[@name='alertDialogTheme']") is None,
      "Phone dialog styling must not leak into the TV theme")

manifest = ET.parse(ROOT / "app/src/main/AndroidManifest.xml").getroot()
application = manifest.find("application")
check(application is not None and application.get(f"{ANDROID}theme") == "@style/MobileTheme",
      "The application default must be the phone theme so phone alert dialogs inherit the custom surface")
activity_themes = {a.get(f"{ANDROID}name"): a.get(f"{ANDROID}theme") for a in application.findall("activity")}
for activity_name, theme_name in activity_themes.items():
    if activity_name.rsplit(".", 1)[-1] in {"HomeActivity", "VodDetailsActivity", "EpgGuideActivity", "SeriesEpisodesActivity", "PlayerActivity", "SourceManagerActivity", "SettingsActivity", "SourceActivity"}:
        check(theme_name == "@style/TVTheme", f"Legacy TV activity {activity_name} must retain its separate TV theme")

# The actual phone surfaces involved in the reported issue must build AppCompat dialogs.
for relative in ("ui/MobileVodDetailsActivity.kt", "ui/DownloadsActivity.kt",
                 "ui/MobileSettingsActivity.kt", "ui/MobileSecurityActivity.kt",
                 "ui/MobileSourceManagerActivity.kt", "ui/MobileBackupActivity.kt",
                 "ui/MobileSeriesActivity.kt", "ui/MobileLiveActivity.kt"):
    source_text = (SRC / relative).read_text()
    check("import androidx.appcompat.app.AlertDialog" in source_text or "androidx.appcompat.app.AlertDialog.Builder" in source_text,
          f"{relative} must use the themed AppCompat AlertDialog")


for relative in ("ui/ContentActions.kt", "ui/ExternalMediaHandoff.kt"):
    source_text = (SRC / relative).read_text()
    check("import androidx.appcompat.app.AlertDialog" in source_text or "androidx.appcompat.app.AlertDialog.Builder" in source_text,
          f"Shared phone dialog component {relative} must use the themed AppCompat AlertDialog")

# Mobile-prefixed activities must not bypass the shared theme with framework dialogs.
for mobile_source in (SRC / "ui").glob("Mobile*Activity.kt"):
    source_text = mobile_source.read_text()
    check("import android.app.AlertDialog" not in source_text,
          f"{mobile_source.name} must not bypass the AppCompat dialog theme")

shape = ET.parse(ROOT / "app/src/main/res/drawable/mobile_dialog_background.xml").getroot()
check(shape.tag.endswith("inset"), "Dialog background must keep safe outer insets")
shape_child = list(shape)[0]
check(shape_child.tag.endswith("shape"), "Dialog background must be a shape drawable")
check(shape_child.find("corners") is not None, "Dialog background must have rounded corners")

backup = (SRC / "ui/MobileBackupActivity.kt").read_text()
check("import androidx.appcompat.app.AlertDialog" in backup and "import android.app.AlertDialog" not in backup,
      "Phone backup screens must use AppCompat dialogs")

m3u = (ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/provider/M3uProvider.kt").read_text()
health = (SRC / "data/SourceHealth.kt").read_text()
mobile_source_manager = (SRC / "ui/MobileSourceManagerActivity.kt").read_text()
tv_source_manager = (SRC / "ui/SourceManagerActivity.kt").read_text()
source_ui = (SRC / "ui/MobileSourceActivity.kt").read_text()
check("fun probeStream(input: InputStream): String" in m3u,
      "Local M3U Test must inspect selected document contents")
check("hasAbsoluteStreamScheme(line)" in m3u and "relative stream paths" in m3u,
      "Local M3U import must reject unresolvable relative media links with a clear reason")
check("contentResolver.openInputStream(Uri.parse(source.server))" in health and "M3uProvider.probeStream(it)" in health,
      "SourceHealth must open and validate a SAF document")
check("SourceHealth.test(source, applicationContext)" in mobile_source_manager and
      "!isFinishing && !isDestroyed && dialog.isShowing" in mobile_source_manager,
      "Phone source test must validate local files and not update a dismissed dialog")
check("SourceHealth.test(source,applicationContext)" in tv_source_manager,
      "TV source test must validate local M3U files too")
check("editing = source.copy(id = newlyCreatedSourceId)" in source_ui and
      "Retry catalogue import" in source_ui and "db.removeSource(newlyCreatedSourceId)" not in source_ui and
      "editing = originalSource" in source_ui and "SourceSelection.setEnabled" in source_ui,
      "A failed first import must retain and select its saved source for retry; a failed edit restores its prior source")

print("PASS: 0.10.68 phone dialog theme, source-test lifecycle and local M3U contracts")

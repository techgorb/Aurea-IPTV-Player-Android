#!/usr/bin/env python3
"""Compatibility name retained for the active AUREA Minimal Dark native UI guard."""
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
MAIN = ROOT / "app/src/main"
UI = MAIN / "java/com/techgorb/iptv/nativeapp/ui"

def read(path: Path) -> str:
    if not path.is_file():
        raise AssertionError(f"Missing required source: {path.relative_to(ROOT)}")
    return path.read_text(encoding="utf-8")

checks: list[tuple[str, bool]] = []
def check(name: str, condition: bool) -> None:
    checks.append((name, bool(condition)))

mobile = read(UI / "MobileUi.kt")
tv = read(UI / "TvUi.kt")
aurea = read(UI / "AureaStyle.kt")
nav = read(UI / "MobileNavigation.kt")
choice = read(UI / "MobileChoiceDialog.kt")
dropdown = read(UI / "MobileDropdown.kt")
sheet = read(UI / "PlayerActionSheet.kt")
chrome = read(UI / "UnifiedPlayerChrome.kt")
live = read(UI / "MobileLiveActivity.kt")

check("Phone design tokens match the approved Minimal Dark prototype", all(token in mobile for token in (
    "0xFF0B0D10", "0xFF11151A", "0xFF171D23", "0xFF202830", "0xFFF1F2F3",
    "0xFFA0A8B0", "0xFF707B85", "0xFF83A9C4", "0xFFA6C5DA", "0xFF253747", "0xFF28313A", "0xFFDBE5EB")))
check("Primary phone action is a flat light button with dark ink", "setColor(PRIMARY_BUTTON)" in mobile and "setTextColor(PRIMARY_INK)" in mobile)
check("TV design tokens share the same Minimal Dark palette", all(token in tv for token in (
    "Color.rgb(11,13,16)", "Color.rgb(17,21,26)", "Color.rgb(241,242,243)",
    "Color.rgb(160,168,176)", "Color.rgb(131,169,196)", "Color.rgb(40,49,58)")))
check("TV focus and raised surfaces use neutral cool slate states", "Color.rgb(37,55,71)" in aurea and "Color.rgb(64,51,36)" not in aurea)
check("Phone navigation uses shared selection and surface tokens", "MobileUi.ACCENT_SOFT" in nav and "MobileUi.PANEL" in nav)
check("Choice dialog, dropdown and player sheet all use shared Minimal Dark surfaces", all(x in choice for x in ("0xF511151A", "MobileUi.STROKE")) and all(x in dropdown for x in ("MobileUi.MUTED", "MobileUi.TEXT", "0x5528313A", "viewportWidth")) and all(x in sheet for x in ("MobileUi.PANEL_OVERLAY", "MobileUi.STROKE")) and "const val PANEL_OVERLAY = 0xF511151A.toInt()" in mobile)
check("Player controls use the shared light primary action and neutral overlays", "0xFFDBE5EB.toInt()" in chrome and "0xFF10161B.toInt()" in chrome)
check("Live preview/drawer retains native portrait/landscape structure", "Configuration.ORIENTATION_LANDSCAPE" in live and "toggleChannelPane()" in live and "landscapeRoot.addView(preview, FrameLayout.LayoutParams(-1, -1))" in live)

# The current theme is not allowed to regress to the previous purple/navy/aqua or warm-brown system.
legacy = ("#080D19", "#10192B", "#15223A", "#1C2D49", "#59C9D1", "#168DB9", "#42D5CE",
          "0xFF080D19", "0xFF10192B", "0xFF59C9D1", "0xFF168DB9", "0xFF42D5CE",
          "Color.rgb(64,51,36)", "Color.rgb(69,55,41)")
main_files = [p for p in MAIN.rglob("*") if p.is_file() and p.suffix.lower() in {".kt", ".xml", ".kts"}]
legacy_hits = [f"{p.relative_to(ROOT)}: {token}" for p in main_files for token in legacy
               if token.lower() in p.read_text(encoding="utf-8", errors="replace").lower()]
check("No retired palette or warm-brown focus tokens remain in app source/resources", not legacy_hits)

styles = read(MAIN / "res/values/styles.xml")
colors = read(MAIN / "res/values/colors.xml")
check("Android mobile/system/dialog theme follows Minimal Dark", "#83A9C4" in styles and "#0B0D10" in styles and "#11151A" in styles and "#0B0D10" in colors)
for drawable in ("tv_focus.xml", "tv_focus_list.xml", "tv_focus_field.xml", "tv_source_tab.xml"):
    body = read(MAIN / "res/drawable" / drawable)
    check(f"{drawable} uses Minimal Dark focus/selection colours", "#253747" in body and "#A6C5DA" in body)

xml_files = list((MAIN / "res").rglob("*.xml")) + [MAIN / "AndroidManifest.xml"]
xml_errors = []
for path in xml_files:
    try: ET.parse(path)
    except ET.ParseError as exc: xml_errors.append(f"{path.relative_to(ROOT)}: {exc}")
check("Android XML resources and manifest remain well-formed", not xml_errors)

for rel in (
    "docs/design/AUREA_Minimal_Dark_Orientation_Prototype.html",
    "docs/design/AUREA_Minimal_Dark_Orientation_Spec.md",
    "docs/design/AUREA_Minimal_Dark_Prototype_QA.txt",
    "docs/design/AUREA_Minimal_Dark_Screen_Contact_Sheet.jpg",
    "docs/design/AUREA_Minimal_Dark_Native_Implementation.md",
):
    path = ROOT / rel
    check(f"Exact UX reference retained: {rel}", path.is_file() and path.stat().st_size > 0)
check("HTML prototype remains documentation only, not a runtime WebView", not (MAIN / "assets/AUREA_Minimal_Dark_Orientation_Prototype.html").exists())

version = read(ROOT / "app/build.gradle.kts")
check("Current app identity remains 0.10.86 / versionCode 181", 'versionName = "0.10.86"' in version and "versionCode = 181" in version)
builder = read(ROOT / "BUILD-IPTV-PLAYER-WINDOWS.bat")
check("Windows stage [7/12] runs the Minimal Dark regression before stage [8/12]", "check-0.10.80-r4.13-minimal-dark-native-ui.ps1" in builder and builder.index("[7/12]") < builder.index("check-0.10.80-r4.13-minimal-dark-native-ui.ps1") < builder.index("[8/12]"))
workflow = read(ROOT / ".github/workflows/android-phone-build.yml")
check("GitHub Actions runs the same Minimal Dark regression", "python3 tests/check-0.10.80-r4.13-minimal-dark-native-ui.py" in workflow)

failed = [name for name, ok in checks if not ok]
for name, ok in checks: print(("PASS: " if ok else "FAIL: ") + name)
if legacy_hits:
    for hit in legacy_hits: print("  RETIRED PALETTE HIT: " + hit)
if xml_errors:
    for error in xml_errors: print("  XML ERROR: " + error)
print(f"Minimal Dark theme compatibility guard: {len(checks)-len(failed)}/{len(checks)} passed")
if failed: sys.exit(1)

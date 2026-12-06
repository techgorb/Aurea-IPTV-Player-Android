#!/usr/bin/env python3
"""Guard the 0.10.80 MobileSettingsActivity TextView import regression."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
settings_path = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileSettingsActivity.kt"
settings = settings_path.read_text(encoding="utf-8")
mobile_ui = (ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileUi.kt").read_text(encoding="utf-8")

checks = {
    "MobileSettingsActivity imports android.widget.TextView":
        "import android.widget.TextView\n" in settings,
    "font-size button collection has the required TextView type":
        "ArrayList<TextView>()" in settings,
    "subtitle colours use the swatch-and-name dropdown":
        "colorDropdown(SubtitleAppearanceSettings.textColors" in settings
        and "colorDropdown(SubtitleAppearanceSettings.backgroundColors" in settings,
    "MobileUi.button returns Android TextView":
        "fun button(context: Context, label: String, onClick: () -> Unit): TextView" in mobile_ui,
}
failed = [label for label, ok in checks.items() if not ok]
for label, ok in checks.items():
    print(("PASS" if ok else "FAIL") + ": " + label)
if failed:
    raise SystemExit("MobileSettingsActivity Kotlin import regression:\n- " + "\n- ".join(failed))
print(f"PASS: {len(checks)}/{len(checks)} TextView compiler-import regression checks")

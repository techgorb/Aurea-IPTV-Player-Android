#!/usr/bin/env python3
"""Exact regression guards for the two Kotlin compiler errors in the user's R4.13.1 build."""
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
UI = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/ui"
aurea = (UI / "AureaStyle.kt").read_text(encoding="utf-8")
chrome = (UI / "UnifiedPlayerChrome.kt").read_text(encoding="utf-8")
tv = (UI / "TvUi.kt").read_text(encoding="utf-8")
mobile = (UI / "MobileUi.kt").read_text(encoding="utf-8")
checks = {
    "AureaStyle kicker uses the defined Minimal Dark TV accent token":
        "setTextColor(TvUi.accent)" in aurea and not re.search(r"setTextColor\(\s*AQUA\s*\)", aurea),
    "TvUi accent remains a valid Int colour token":
        re.search(r"val\s+accent\s*=\s*Color\.rgb\(131,169,196\)", tv) is not None,
    "Mobile and TV accent tokens remain colour-aligned":
        "const val ACCENT = 0xFF83A9C4.toInt()" in mobile and "Color.rgb(131,169,196)" in tv,
    "Unified player background stroke high-bit hex literal is explicitly converted to Int":
        "bg(0xE6222830.toInt(), 11, 0xFF28313A.toInt())" in chrome,
    "Unified player background helper keeps an Int stroke parameter":
        re.search(r"fun\s+bg\(color:\s*Int,\s*radiusDp:\s*Int\s*=\s*12,\s*stroke:\s*Int\s*=", chrome) is not None,
    "No unconverted copy of the failing player stroke call remains":
        "bg(0xE6222830.toInt(), 11, 0xFF28313A)" not in chrome,
}
for name, ok in checks.items():
    print(("PASS: " if ok else "FAIL: ") + name)
failed = [name for name, ok in checks.items() if not ok]
print(f"R4.13.2 Kotlin compiler regression contract: {len(checks)-len(failed)}/{len(checks)} passed")
if failed:
    sys.exit(1)

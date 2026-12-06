#!/usr/bin/env python3
"""Guard the Android View.OnClickListener SAM conversion fixed for 0.10.68."""
from pathlib import Path
root = Path(__file__).resolve().parents[1]
series = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileSeriesActivity.kt").read_text(encoding="utf-8")
gradle = (root / "app/build.gradle.kts").read_text(encoding="utf-8")
assert "setOnClickListener { action() }" in series, "jump-control callback must adapt () -> Unit to View.OnClickListener"
assert "setOnClickListener(action)" not in series, "the direct incompatible callback must not return"
assert 'versionName = "0.10.86"' in gradle and "versionCode = 181" in gradle
print("PASS: MobileSeriesActivity listener SAM conversion and 0.10.86 / code 181 release identity")

#!/usr/bin/env python3
"""Prevent Media3 UnsafeOptInUsageError and phone/Leanback manifest regressions."""
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
BASE = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"
FILES = {
    "BrowserActivity.kt": BASE / "ui/BrowserActivity.kt",
    "IptvPlaybackFactory.kt": BASE / "provider/IptvPlaybackFactory.kt",
    "MobileLiveActivity.kt": BASE / "ui/MobileLiveActivity.kt",
    "MobilePlayerActivity.kt": BASE / "ui/MobilePlayerActivity.kt",
    "PlayerActivity.kt": BASE / "ui/PlayerActivity.kt",
}
for label, path in FILES.items():
    source = path.read_text(encoding="utf-8")
    assert "import androidx.annotation.OptIn" in source, f"{label}: AndroidX OptIn import missing"
    assert "@OptIn(UnstableApi::class)" in source, f"{label}: class-level Media3 opt-in missing"
    assert "import androidx.media3.common.util.UnstableApi" in source, f"{label}: UnstableApi import missing"
    assert "import kotlin.OptIn" not in source, f"{label}: incorrect Kotlin OptIn import"
    print(f"PASS: {label} explicitly opts into Media3 using androidx.annotation.OptIn")

manifest = ET.parse(ROOT / "app/src/main/AndroidManifest.xml").getroot()
android = "{http://schemas.android.com/apk/res/android}"
features = manifest.findall("uses-feature")
assert not any(item.get(android + "name") == "android.software.leanback" for item in features),     "Phone app must not advertise Leanback without a TV launcher"
touch = [item for item in features if item.get(android + "name") == "android.hardware.touchscreen"]
assert len(touch) == 1 and touch[0].get(android + "required") == "true",     "Phone app must continue to require touchscreen hardware"
launcher = [a for a in manifest.findall(".//activity") if a.get(android + "name") == ".ui.MobileHomeActivity"]
assert len(launcher) == 1 and launcher[0].get(android + "exported") == "true"
categories = [c.get(android + "name") for c in launcher[0].findall(".//category")]
assert "android.intent.category.LAUNCHER" in categories
assert "android.intent.category.LEANBACK_LAUNCHER" not in categories
print("PASS: manifest advertises a phone launcher, not unsupported Leanback TV support")

builder = (ROOT / "BUILD-IPTV-PLAYER-WINDOWS.bat").read_text(encoding="utf-8")
workflow = (ROOT / ".github/workflows/android-phone-build.yml").read_text(encoding="utf-8")
release_script = (ROOT / "scripts/build-phone-release.ps1").read_text(encoding="utf-8")
assert "build-phone-release.ps1" in builder
assert ":app:lintDebug" in release_script and ":app:lintDebug" in workflow
assert "--continue" in release_script and "--continue" in workflow
print("PASS: Windows and CI release gates keep Android lint as a mandatory, non-suppressed gate")

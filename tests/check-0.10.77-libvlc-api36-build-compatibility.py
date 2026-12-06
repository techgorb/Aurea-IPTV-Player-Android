#!/usr/bin/env python3
"""Regression guard for LibVLC 3.7.7's Android API 36 build requirement."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
read = lambda p: (ROOT / p).read_text(encoding="utf-8")
app = read("app/build.gradle.kts")
root = read("build.gradle.kts")
wrapper = read("gradle/wrapper/gradle-wrapper.properties")
bat = read("BUILD-IPTV-PLAYER-WINDOWS.bat")
ps1 = read("scripts/check-gradle-build-config.ps1")
native = read("scripts/build-native-debug.ps1")
workflow = read(".github/workflows/android-phone-build.yml")
readme = read("README.md")
start = read("START-HERE-0.10.80.txt")

checks = {
    "LibVLC 3.7.7 retained": "org.videolan.android:libvlc-all:3.7.7" in app,
    "compileSdk raised to API 36": "compileSdk = 36" in app,
    "minSdk remains 29": "minSdk = 29" in app,
    "targetSdk remains 34": "targetSdk = 34" in app,
    "AGP 8.10.1 selected": bool(re.search(r'com\.android\.application"\) version "8\.10\.1"', root)),
    "Gradle 8.11.1 selected": "gradle-8.11.1-bin.zip" in wrapper,
    "Kotlin Gradle Plugin remains 2.2.21": 'version "2.2.21"' in root,
    "Windows builder checks Android 36 platform": r"platforms\android-36\android.jar" in bat,
    "PowerShell preflight checks Android 36": r"platforms\android-36\android.jar" in ps1,
    "Native build script checks Android 36": r"platforms\android-36\android.jar" in native,
    "Native build script checks Build Tools 35.0.0": r"build-tools\35.0.0\aapt.exe" in native,
    "CI installs Android 36 platform": "platforms;android-36" in workflow,
    "CI retains compatible build-tools 35.0.0": "build-tools;35.0.0" in workflow and "build-tools/35.0.0/aapt" in workflow,
    "README explains API 36 requirement": "Android SDK Platform 36" in readme,
    "Start guide explains API 36 requirement": "Android SDK Platform 36" in start,
    "PowerShell pins AGP 8.10.1": "$agp -ne '8.10.1'" in ps1,
    "PowerShell pins Gradle 8.11.1": "$gradle -ne '8.11.1'" in ps1,
    "PowerShell enforces compileSdk 36": r"compileSdk\s*=\s*36" in ps1,
    "PowerShell leaves targetSdk out of migration": "targetSdk = 34" in app,
}
failed = [name for name, ok in checks.items() if not ok]
if failed:
    raise SystemExit("LibVLC/API36 build compatibility regression failed: " + "; ".join(failed))
print(f"PASS: {len(checks)}/{len(checks)} LibVLC 3.7.7 API 36 toolchain and Windows/CI guards")

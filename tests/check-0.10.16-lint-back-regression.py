#!/usr/bin/env python3
"""Prevent the app-lock MissingSuperCall lint regression."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
lock = (ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/AppLockActivity.kt").read_text(encoding="utf-8")
gradle = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
builder = (ROOT / "BUILD-IPTV-PLAYER-WINDOWS.bat").read_text(encoding="utf-8")
workflow = (ROOT / ".github/workflows/android-phone-build.yml").read_text(encoding="utf-8")
release_script = (ROOT / "scripts/build-phone-release.ps1").read_text(encoding="utf-8")
checks = {
    "app lock consumes Back via OnBackPressedDispatcher": "onBackPressedDispatcher.addCallback(this" in lock,
    "dispatcher callback handles Back while locked": "override fun handleOnBackPressed()" in lock,
    "deprecated onBackPressed override removed": "override fun onBackPressed()" not in lock,
    "Activity callback import is declared": "import androidx.activity.OnBackPressedCallback" in lock,
    "release version is 0.10.86 / code 181": 'versionCode = 181' in gradle and 'versionName = "0.10.86"' in gradle,
    "Windows builder calls the dedicated PowerShell release script": "build-phone-release.ps1" in builder,
    "PowerShell release script continues diagnostics": "--continue" in release_script,
    "PowerShell release script exports the full lint report": "lint-results-debug.txt" in release_script and "COMPLETE ANDROID LINT REPORT" in release_script,
    "failed release gate removes any APK assembled under --continue": "Remove-Item -LiteralPath $DebugApk -Force" in release_script,
    "CI release gate runs lint and continues diagnostics": ":app:lintDebug" in workflow and "--continue" in workflow,
}
for label, ok in checks.items():
    print(("PASS" if ok else "FAIL") + ": " + label)
assert all(checks.values()), "App-lock lint regression or diagnostic release-gate regression detected"

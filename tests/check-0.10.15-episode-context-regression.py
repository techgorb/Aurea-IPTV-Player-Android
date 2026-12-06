#!/usr/bin/env python3
"""Regression guard for Activity Context use inside the Series RecyclerView adapter."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
source_path = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileSeriesActivity.kt"
source = source_path.read_text(encoding="utf-8")
start = source.index("private inner class EpisodeAdapter")
# EpisodeAdapter is the final nested class in MobileSeriesActivity.
end = source.index("\n    }\n}", start) + len("\n    }")
adapter = source[start:end]

checks = {
    "adapter declares an explicitly typed Activity Context": "private val activityContext:android.content.Context" in adapter,
    "adapter Context is resolved from the enclosing Activity": "get() = this@MobileSeriesActivity" in adapter,
    "thumbnail dimensions use Activity Context": "MobileUi.dp(activityContext,104),MobileUi.dp(activityContext,62)" in adapter,
    "play affordance dimensions use Activity Context": "MobileUi.dp(activityContext,34),MobileUi.dp(activityContext,44)" in adapter,
    "divider dimension uses Activity Context": "MobileUi.dp(activityContext,1)" in adapter,
    "no adapter receiver is passed as Context to MobileUi.dp": "MobileUi.dp(this," not in adapter,
}
for label, ok in checks.items():
    print(f"{'PASS' if ok else 'FAIL'}: {label}")
assert all(checks.values()), "EpisodeAdapter Context regression detected"

# Release builds must execute Android's real type compiler from clean outputs.
builder = (ROOT / "BUILD-IPTV-PLAYER-WINDOWS.bat").read_text(encoding="utf-8")
workflow = (ROOT / ".github/workflows/android-phone-build.yml").read_text(encoding="utf-8")
release_script = (ROOT / "scripts/build-phone-release.ps1").read_text(encoding="utf-8")
assert "build-phone-release.ps1" in builder and "clean" in release_script and ":app:compileDebugKotlin" in release_script, "Windows builder is missing clean Kotlin compile gate"
assert "clean :app:compileDebugKotlin" in workflow, "CI workflow is missing clean Kotlin compile gate"
print("PASS: Windows and CI release gates run clean Android Kotlin compilation")

#!/usr/bin/env python3
"""Prevent Media3 UnstableApi from being scoped with Kotlin's ineffective OptIn."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
TARGETS = [
    ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/PlaybackKeepAliveService.kt",
    ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/PlayerBackgroundRuntime.kt",
]
for path in TARGETS:
    source = path.read_text(encoding="utf-8")
    assert "import androidx.annotation.OptIn" in source, f"Missing AndroidX OptIn import: {path.name}"
    assert "import androidx.media3.common.util.UnstableApi" in source, f"Missing Media3 marker import: {path.name}"
    assert re.search(r"@OptIn\(UnstableApi::class\)\s*(?:class|object)\s+", source), f"Media3 annotation must scope the declaration: {path.name}"

# Every source file that scopes Media3 with @OptIn must use the AndroidX annotation.
for path in (ROOT / "app/src/main/java").rglob("*.kt"):
    source = path.read_text(encoding="utf-8")
    if "@OptIn(UnstableApi::class)" in source:
        assert "import androidx.annotation.OptIn" in source, f"Incorrect/default Kotlin OptIn in {path}"


worker_path = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/data/OfflineDownloadWorker.kt"
worker_source = worker_path.read_text(encoding="utf-8")
assert "import androidx.annotation.OptIn" in worker_source
assert "import androidx.media3.common.util.UnstableApi" in worker_source
assert "import kotlin.OptIn" not in worker_source
assert re.search(r"@OptIn\(UnstableApi::class\)\s+private fun resetCacheAfterChangedSource\s*\(", worker_source), \
    "OfflineDownloadWorker.resetCacheAfterChangedSource must opt in to Media3 UnstableApi"

app_gradle = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
assert 'versionName = "0.10.86"' in app_gradle and "versionCode = 181" in app_gradle
assert not (ROOT / "app/lint-baseline.xml").exists(), "Do not hide Lint findings in a baseline."
print("PASS: Media3 UnstableApi uses androidx.annotation.OptIn throughout; no lint baseline; version 0.10.86/code 181.")

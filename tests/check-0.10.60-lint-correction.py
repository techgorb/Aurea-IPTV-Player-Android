#!/usr/bin/env python3
"""Regression guards for the 0.10.59 Media3 Lint error and nearby real warnings."""
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
BASE = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"
worker = (BASE / "data/OfflineDownloadWorker.kt").read_text(encoding="utf-8")
assert "import androidx.annotation.OptIn" in worker
assert "import androidx.media3.common.util.UnstableApi" in worker
assert "import kotlin.OptIn" not in worker
assert "@OptIn(UnstableApi::class)\n    private suspend fun runDownload" in worker
assert "@OptIn(UnstableApi::class)\n    private fun resetCacheAfterChangedSource" in worker
assert worker.count("OfflineMediaCache.remove(applicationContext, cacheId)") == 2

live = (BASE / "ui/MobileLiveActivity.kt").read_text(encoding="utf-8")
tv_player = (BASE / "ui/PlayerActivity.kt").read_text(encoding="utf-8")
assert "Player.STATE_IDLE -> Unit" in live
assert "Player.STATE_IDLE -> Unit" in tv_player

mobile_player = (BASE / "ui/MobilePlayerActivity.kt").read_text(encoding="utf-8")
assert "override fun onSingleTapConfirmed(e: MotionEvent): Boolean = surface.performClick()" in mobile_player
assert "surface.setOnClickListener" in mobile_player

manifest = ET.parse(ROOT / "app/src/main/AndroidManifest.xml").getroot()
android = "{http://schemas.android.com/apk/res/android}"
application = manifest.find("application")
assert application is not None
assert application.get(android + "allowBackup") == "false"
assert application.get(android + "dataExtractionRules") == "@xml/data_extraction_rules"
assert application.get(android + "fullBackupContent") == "@xml/backup_rules"
for name in ("data_extraction_rules.xml", "backup_rules.xml"):
    path = ROOT / "app/src/main/res/xml" / name
    parsed = ET.parse(path).getroot()
    assert parsed.tag in {"data-extraction-rules", "full-backup-content"}
    assert parsed.find(".//exclude[@domain='root'][@path='.']") is not None

app_gradle = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
assert 'versionName = "0.10.86"' in app_gradle and "versionCode = 181" in app_gradle
assert not (ROOT / "app/lint-baseline.xml").exists()
print("PASS: Media3 lint call site; player-state coverage; accessible tap handling; explicit OS backup exclusions; 0.10.86/code 181.")

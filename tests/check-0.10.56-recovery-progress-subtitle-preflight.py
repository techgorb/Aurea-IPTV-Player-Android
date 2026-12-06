#!/usr/bin/env python3
"""Guard recovery/progress/subtitle preflight checks against false negatives."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
read = lambda rel: (ROOT / rel).read_text(encoding="utf-8")
recovery = read("app/src/main/java/com/techgorb/iptv/nativeapp/ui/PlaybackRecoveryManager.kt")
progress = read("app/src/main/java/com/techgorb/iptv/nativeapp/data/OfflineDownloadProgressStore.kt")
worker = read("app/src/main/java/com/techgorb/iptv/nativeapp/data/OfflineDownloadWorker.kt")
player = read("app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobilePlayerActivity.kt")
preflight = read("scripts/check-phone-regressions.ps1")

assert re.search(r"resolveUrl\(state\.context,\s*state\.source,\s*state\.item,\s*forcePortalHandshake\s*=\s*rejected\)", recovery)
assert "clientRefreshAttempted" in recovery
assert "player.setMediaItem(refreshedItem, position)" in recovery
assert re.search(r"(?s)suppliedTotal\.takeIf\s*\{\s*it\s*>\s*0L\s*\}\s*\?:\s*preferences\.getLong", progress)
assert re.search(r"(?s)val safeTotal\s*=\s*total\.takeIf\s*\{\s*it\s*>\s*0L\s*\}\s*\?:\s*previousTotal", worker)
assert "enableDownloadedSubtitle(downloaded.first)" in player
assert "savedSubtitle?.let { enableDownloadedSubtitle(it.file) }" in player
# The Windows gate must use whitespace-tolerant / multiline-aware versions of these checks.
assert "forcePortalHandshake\\s*=\\s*rejected" in preflight
assert "(?s)suppliedTotal" in preflight
assert "enableDownloadedSubtitle\\(downloaded\\.first\\)" in preflight
print("PASS: Windows preflight accurately verifies URL refresh/retry, retained Content-Length totals, and immediate/restored downloaded-subtitle activation.")

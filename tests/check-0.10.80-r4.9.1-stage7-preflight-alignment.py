#!/usr/bin/env python3
"""Prevent repeated R4.9 stage-[7/12] PowerShell/source contract drift."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"
ps = (ROOT / "scripts/check-phone-regressions.ps1").read_text(encoding="utf-8")
service = (SRC / "ui/PlaybackKeepAliveService.kt").read_text(encoding="utf-8")
resolver = (SRC / "ui/AutoNextEpisodeResolver.kt").read_text(encoding="utf-8")
order = (SRC / "ui/SeasonEpisodeOrder.kt").read_text(encoding="utf-8")
batch = (ROOT / "BUILD-IPTV-PLAYER-WINDOWS.bat").read_text(encoding="ascii")

def require(ok: bool, message: str) -> None:
    if not ok:
        raise SystemExit("FAIL: " + message)
    print("PASS: " + message)

# 1) Background controls now use Media3 MediaLibrarySession. The visible Android
# notification is explicitly MediaStyle-backed by that session's platform token.
require("class PlaybackKeepAliveService : MediaLibraryService()" in service and
        "MediaLibrarySession.Builder(this, wrapped, libraryCallback)" in service and
        "Notification.MediaStyle()" in service and
        "setMediaSession(session.platformToken)" in service and
        all(x in service for x in ("ACTION_PLAY", "ACTION_PAUSE", "ACTION_STOP")),
        "implementation exposes MediaLibrarySession, session-backed MediaStyle notification and Play/Pause/Stop")
require("MediaLibrarySession\\.Builder" in ps and "Notification\\.MediaStyle" in ps and
        "setMediaSession\\(session\\.platformToken\\)" in ps and
        all(x in ps for x in ("ACTION_PLAY", "ACTION_PAUSE", "ACTION_STOP")) and
        r'MediaSession\(this, "AUREA Playback"\)' not in ps,
        "PowerShell notification guard checks the current Media3 session, not the retired platform constructor")

# 2) UI visibility is written by the Activity/runtime and only read by the
# service. The service must not be required to call the Activity setter.
require("if (!PlayerBackgroundRuntime.isPlayerUiVisible()) stopIfOwnerStillCurrent(player)" in service and
        "$service -notmatch 'isPlayerUiVisible'" in ps and
        "$service -notmatch 'setPlayerUiVisible'" not in ps,
        "PowerShell Android Auto guard checks the service-side UI visibility reader")

# 3) Resolver method names are season-first ordering APIs, not the removed
# isAfter helper. Keep PowerShell's exact required method names aligned.
require("SeasonEpisodeOrder.nextAfter" in resolver and
        "SeasonEpisodeOrder.nextConsecutiveAfter" in resolver and
        "isCompleteSequenceSet" in resolver and "isCompleteStalkerSeason" in resolver and
        "fun <T> nextAfter(" in order and "fun <T> nextConsecutiveAfter(" in order,
        "implementation uses numeric season-first resolver and completeness guards")
require("SeasonEpisodeOrder\\.nextAfter" in ps and
        "SeasonEpisodeOrder\\.nextConsecutiveAfter" in ps and
        "isCompleteSequenceSet" in ps and "isCompleteStalkerSeason" in ps and
        r"SeasonEpisodeOrder\.isAfter" not in ps,
        "PowerShell auto-next guard checks the shipped resolver methods, not a retired helper")

# 4) Ensure the checks are actually called by the batch and by CI. This guards
# against a correct test file that is accidentally no longer part of release.
workflow = (ROOT / ".github/workflows/android-phone-build.yml").read_text(encoding="utf-8")
require('powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File ".\\scripts\\check-phone-regressions.ps1"' in batch,
        "12-stage Windows batch invokes the repaired phone regression preflight")
require("tests/check-0.10.80-r4.9.1-stage7-preflight-alignment.py" in workflow,
        "CI runs the permanent stage-7 PowerShell/source alignment regression")
compile_contract = ROOT / "tests/check-0.10.80-r4.9.2-compile-regressions.ps1"
compile_ci = "tests/check-0.10.80-r4.9.2-compile-regressions.py" in workflow
require(compile_contract.is_file() and
        'tests\\check-0.10.80-r4.9.2-compile-regressions.ps1' in batch and
        compile_ci,
        "Windows stage [7/12] and CI both run the R4.9.2 compile-error regression contract")
print("PASS: R4.9.1 stage-[7/12] preflight/source alignment checks completed.")

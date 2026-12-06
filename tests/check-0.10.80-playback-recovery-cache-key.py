#!/usr/bin/env python3
"""Guard the Media3 recovery custom-cache-key state and every owner handoff."""
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
BASE = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"
recovery = (BASE / "ui/PlaybackRecoveryManager.kt").read_text(encoding="utf-8")
mobile = (BASE / "ui/MobilePlayerActivity.kt").read_text(encoding="utf-8")
service = (BASE / "ui/PlaybackKeepAliveService.kt").read_text(encoding="utf-8")
runtime = (BASE / "ui/PlayerBackgroundRuntime.kt").read_text(encoding="utf-8")
factory = (BASE / "provider/IptvPlaybackFactory.kt").read_text(encoding="utf-8")
preflight = (ROOT / "scripts/check-phone-regressions.ps1").read_text(encoding="utf-8")
workflow = (ROOT / ".github/workflows/android-phone-build.yml").read_text(encoding="utf-8")

state_start = recovery.find("private class State(")
state_end = recovery.find("    ) {", state_start)
state_decl = recovery[state_start:state_end] if state_start >= 0 and state_end > state_start else ""
attach_start = recovery.find("fun attach(")
attach_end = recovery.find("    ) {", attach_start)
attach_decl = recovery[attach_start:attach_end] if attach_start >= 0 and attach_end > attach_start else ""

checks = {
    "State declares a typed custom cache-key property": bool(re.search(r"var\s+cacheKey\s*:\s*String", state_decl)),
    "attach exposes a backward-compatible default cacheKey argument": bool(re.search(r'cacheKey\s*:\s*String\s*=\s*""', attach_decl)),
    "new State instance receives attach cacheKey": bool(re.search(r"State\(appContext,\s*player,\s*source,\s*item,\s*url,\s*mimeType,\s*offline,\s*cacheBackedOffline,\s*cacheKey\)", recovery)),
    "reattaching an existing player refreshes a nonblank custom cache key": "if (cacheKey.isNotBlank()) existing.cacheKey = cacheKey" in recovery,
    "both provider URL refresh paths reuse the recovery state's custom cache key": recovery.count("player, freshUrl, state.source.server, state.mimeType, state.cacheKey") == 2 and recovery.count("state.cacheKey") == 3 and 'state.cacheKey = ""' in recovery,
    "Media3 factory applies nonblank custom keys to MediaItems": 'if (customCacheKey.isNotBlank()) setCustomCacheKey(customCacheKey)' in factory,
    "Activity retention attach restores the snapshot cache key": "cacheKey = retained.cacheKey" in mobile,
    "normal Activity attach passes the active cache key": "cacheKey = activeOfflineCacheKey" in mobile,
    "decoder-replacement Activity attach passes the active cache key": mobile.count("cacheKey = activeOfflineCacheKey") == 2,
    "background-service attach passes the runtime snapshot cache key": "cacheKey = active.cacheKey" in service,
    "runtime snapshot and keep method retain the custom key": "val cacheKey: String" in runtime and re.search(r'cacheKey\s*:\s*String\s*=\s*""', runtime) is not None,
    "Windows stage-7 preflight checks the recovery cache-key property and callers": all(token in preflight for token in (
        r"var\s+cacheKey\s*:\s*String", r'cacheKey\s*:\s*String\s*=\s*""', r"cacheKey = retained\.cacheKey",
        r"cacheKey = activeOfflineCacheKey", r"cacheKey = active\.cacheKey", r"state\.cacheKey"
    )),
    "this compiler regression runs in CI": "tests/check-0.10.80-playback-recovery-cache-key.py" in workflow,
}

for label, ok in checks.items():
    print(("PASS" if ok else "FAIL") + ": " + label)
failed = [label for label, ok in checks.items() if not ok]
if failed:
    print("Playback recovery cache-key contract failed:\n- " + "\n- ".join(failed))
    sys.exit(1)
print(f"PASS: {len(checks)}/{len(checks)} playback recovery cache-key contracts")

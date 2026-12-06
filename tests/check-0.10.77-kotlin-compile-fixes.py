#!/usr/bin/env python3
"""Regression guards for compile errors found by the 0.10.80 Windows build."""
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
BASE = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"
recovery = (BASE / "ui/PlaybackRecoveryManager.kt").read_text(encoding="utf-8")
vlc = (BASE / "ui/VlcFallbackActivity.kt").read_text(encoding="utf-8")
source_resolver = (BASE / "provider/SourceMediaResolver.kt").read_text(encoding="utf-8")
phone_gate = (ROOT / "scripts/check-phone-regressions.ps1").read_text(encoding="utf-8")
workflow = (ROOT / ".github/workflows/android-phone-build.yml").read_text(encoding="utf-8")

# The resolver is the final method before bufferAhead; slice that known section
# so nested branch braces do not truncate the source contract.
resolver_start = recovery.find("private suspend fun resolveUrl(")
resolver_end = recovery.find("private fun bufferAhead(", resolver_start)
resolver_body = recovery[resolver_start:resolver_end] if resolver_start >= 0 and resolver_end > resolver_start else ""
resolver_match = bool(resolver_body) and "SourceMediaResolver.resolve(" in resolver_body and "forceProviderRefresh = forcePortalHandshake" in resolver_body

checks = {
    "URL resolver receives Context explicitly": bool(re.search(r"private\s+suspend\s+fun\s+resolveUrl\(context:\s*Context,", resolver_body)),
    "provider recovery caller passes state.context": bool(re.search(
        r"resolveUrl\(state\.context,\s*state\.source,\s*state\.item,\s*forcePortalHandshake\s*=\s*rejected\)", recovery)),
    "M3U capability uses the resolver Context parameter through the shared source resolver": resolver_match and "XtreamM3uApiCapability.resolvePlaybackUrl(context, source, item)" in source_resolver,
    "URL resolver has no out-of-scope State reference": not bool(re.search(r"\bstate\.", resolver_body)) if resolver_body else False,
    "VLC speedButton is declared as an Activity property": bool(re.search(r"private\s+lateinit\s+var\s+speedButton\s*:\s*TextView", vlc)),
    "VLC speedButton comes from shared chrome before playback initialization": vlc.find("speedButton = playerChrome.speedButton") >= 0 and vlc.find("buildPlayerUi()") < vlc.find("initializeVlc(request.url"),
    "Windows phone preflight expects the context-aware resolver": r"resolveUrl\(state\.context,\s*state\.source" in phone_gate,
    "Windows phone preflight checks speedButton declaration": r"speedButton\s*:\s*TextView" in phone_gate,
    "Kotlin compile-fix check is run in CI": "tests/check-0.10.77-kotlin-compile-fixes.py" in workflow,
}

for label, ok in checks.items():
    print(("PASS" if ok else "FAIL") + ": " + label)
if not all(checks.values()):
    sys.exit(1)
print(f"PASS: {len(checks)}/{len(checks)} Kotlin compile-fix contracts")

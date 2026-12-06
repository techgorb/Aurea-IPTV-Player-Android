#!/usr/bin/env python3
"""Catch stale CI paths and stale Windows PowerShell version assertions before Gradle."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
app = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
workflow = (ROOT / ".github/workflows/android-phone-build.yml").read_text(encoding="utf-8")
assert 'versionName = "0.10.86"' in app and 'versionCode = 181' in app
refs = sorted(set(re.findall(r"(?:tests|scripts)/[A-Za-z0-9_./-]+\.(?:py|sh)", workflow)))
assert "tests/check-0.10.80-phone-preflight-contract.py" in workflow, "CI must execute the 0.10.80 phone preflight source contract."
windows_batch = (ROOT / "BUILD-IPTV-PLAYER-WINDOWS.bat").read_text(encoding="ascii")
# The Windows build is the user's release path. Resolve every PowerShell script
# invoked by the batch file before shipping; a stale filename must fail here,
# not during stage 7 or later on the user's laptop.
windows_refs = re.findall(r'-File\s+"\.\\([^"]+\.ps1)"', windows_batch, flags=re.IGNORECASE)
assert windows_refs, "Windows builder must invoke its checked PowerShell gates."
missing_windows_refs = [ref for ref in windows_refs if not (ROOT / ref.replace("\\", "/")).is_file()]
assert not missing_windows_refs, "Windows batch references missing PowerShell scripts: " + ", ".join(missing_windows_refs)
assert len(windows_refs) == 25, f"Expected 25 mandatory Windows PowerShell gates; found {len(windows_refs)}. Review the 12-stage builder."
for stage in range(1, 13):
    assert f"[{stage}/12]" in windows_batch, f"Windows builder is missing stage marker [{stage}/12]."
provider_windows_gate = ROOT / "tests/check-0.10.82-provider-routing.ps1"
assert provider_windows_gate.is_file(), "Windows stage 7 must have the R4.16 multi-source preflight."
assert '".\\tests\\check-0.10.82-provider-routing.ps1"' in windows_batch, "Windows batch must execute the R4.16 provider preflight in stage 7."
source_import_gate = ROOT / "tests/check-0.10.83-source-import-and-xtream-fallback.ps1"
assert source_import_gate.is_file(), "Windows stage 7 must have the R4.17 source-import and Xtream fallback preflight."
assert '".\\tests\\check-0.10.83-source-import-and-xtream-fallback.ps1"' in windows_batch, "Windows batch must execute the R4.17 source-import preflight in stage 7."
assert "tests/check-0.10.83-source-import-and-xtream-fallback.py" in workflow, "CI must execute the R4.17 source-import regression contract."
assert "tests/check-0.10.86-reference-capture-vod-regressions.py" in workflow, "CI must execute the new reference-capture/VOD contract."
assert "python3 tests/check-reference-capture-boundary.py" in workflow, "CI must keep captures reference-only and block runtime impersonation."
assert "python3 tests/check-provider-catalogue-count-contract.py" in workflow, "CI must validate only the sanitized provider-catalogue reference fixture."
assert (ROOT / "tests/check-0.10.86-reference-capture-vod-regressions.ps1").is_file(), "Windows stage 7 must have the new reference-capture/VOD guard."
assert 'check-0.10.86-reference-capture-vod-regressions.ps1' in windows_batch, "Windows stage 7 must execute the new reference-capture/VOD guard."
assert 'check-windows-preflight-portability.ps1' in windows_batch, "Windows stage 7 must run the interpreter-independent PowerShell preflight portability guard."
assert "tests/check-0.10.86-windows-preflight-portability.py" in workflow, "CI must verify PowerShell/Python regression contract parity and Windows portability."
range_gate = (ROOT / "tests/check-0.10.86-reference-capture-vod-regressions.ps1").read_text(encoding="ascii")
assert r"responseBodyLength < 0L \|\| responseBodyLength == declaredRangeBytes" in range_gate, "Windows VOD gate must mirror the actual Kotlin response-body/range-length comparison."
assert r"declaredRangeBytes == responseBodyLength" not in range_gate, "Reject the previous reversed VOD range assertion."
assert "REFERENCE-CAPTURE / VOD PREFLIGHT FAILED:" in range_gate, "Stage 7 must label captures as reference-only, not as an app component."
missing = [ref for ref in refs if not (ROOT / ref).is_file()]
assert not missing, "CI references missing local files: " + ", ".join(missing)
identity_gate_names = [
    "check-gradle-build-config.ps1",
    "check-offline-media-downloads.ps1",
    "check-opensubtitles-settings.ps1",
    "check-phone-regressions.ps1",
]
identity_gates = [ROOT / "scripts" / name for name in identity_gate_names]
missing_gates = [p.relative_to(ROOT).as_posix() for p in identity_gates if not p.is_file()]
assert not missing_gates, "Missing Windows PowerShell release gates: " + ", ".join(missing_gates)
config_gate = (ROOT / "scripts/check-gradle-build-config.ps1").read_text(encoding="utf-8")
assert "$gateText.Contains($versionCodeGuard)" in config_gate and "$gateText.Contains($versionNameGuard)" in config_gate, (
    "Master PowerShell preflight must inspect child gate regex literals as literal source text, not execute regex matching against the script source."
)
assert "if ($gateText -notmatch" not in config_gate, (
    "Master PowerShell preflight still interprets escaped PowerShell regex source as regex input."
)
stale = []
for path in identity_gates:
    body = path.read_text(encoding="utf-8")
    if any(x in body for x in (r"versionCode\s*=\s*165", r"versionCode\s*=\s*166", r'versionName\s*=\s*"0.10.74"', r'versionName\s*=\s*"0.10.75"')):
        stale.append(path.relative_to(ROOT).as_posix())
    # Require executable PowerShell negative-match checks, not just these
    # tokens in comments or unrelated strings. The backslashes are part of
    # the PowerShell source literals and must be checked literally.
    version_code_guard = "-notmatch 'versionCode\\s*=\\s*181'"
    version_name_guard = "-notmatch 'versionName\\s*=\\s*\"0\\.10\\.86\"'"
    if version_code_guard not in body or version_name_guard not in body:
        stale.append(path.relative_to(ROOT).as_posix() + " (missing executable 0.10.86 / 181 guard)")
assert not stale, "Stale or missing PowerShell release-identity checks: " + ", ".join(sorted(set(stale)))
print(f"PASS: {len(refs)} CI-local Python/shell references and {len(windows_refs)} Windows PowerShell script references exist; all 12 Windows stage markers and {len(identity_gates)} release identity gates match 0.10.86 / code 181.")

assert "tests/check-0.10.80-r4.9-background-android-auto-autonext.py" in workflow, "CI must run category background, Android Auto and cross-season auto-next contracts."
assert "tests/check-0.10.80-r4.9.1-stage7-preflight-alignment.py" in workflow, "CI must reject stale stage-7 PowerShell/source assertions."
assert "tests/run-season-episode-order-autonext-tests.sh" in workflow, "CI must execute the pure Kotlin cross-season ordering tests."

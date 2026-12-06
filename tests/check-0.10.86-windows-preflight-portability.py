#!/usr/bin/env python3
"""Keep the Windows build preflight self-contained and in sync with CI contracts."""
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
BATCH = ROOT / "BUILD-IPTV-PLAYER-WINDOWS.bat"
checks: list[tuple[str, bool]] = []

def check(name: str, ok: bool) -> None:
    checks.append((name, bool(ok)))

def read(path: Path) -> str:
    if not path.is_file():
        raise AssertionError(f"Required build file is missing: {path.relative_to(ROOT)}")
    return path.read_text(encoding="utf-8")

batch = read(BATCH)
invocations = re.findall(
    r'(?im)\bpowershell(?:\.exe)?\s+[^\r\n]*?-File\s+"\.\\([^"\r\n]+\.ps1)"',
    batch,
)
missing = [item for item in invocations if not (ROOT / item.replace("\\", "/")).is_file()]
check("All PowerShell files called by the Windows batch exist in the source tree", bool(invocations) and not missing)
check("Windows batch does not directly invoke a Python interpreter", not re.search(r"(?im)^\s*(?:@?python(?:3|\.exe)?|py(?:\.exe)?)\s+[^\r\n]*\.py(?:\s|$)", batch))

markers = [f"[{i}/12]" for i in range(1, 13)]
positions = [batch.find(marker) for marker in markers]
check("All twelve Windows build stages are present and ordered", all(p >= 0 for p in positions) and positions == sorted(positions))

for name, expected in (
    ("check-0.10.80-r4.11-live-vod-ux", 28),
    ("check-0.10.80-r4.12-feature-preservation", 29),
):
    ps1 = read(ROOT / "tests" / f"{name}.ps1")
    py = read(ROOT / "tests" / f"{name}.py")
    ps_count = len(re.findall(r"(?m)^Add-Check\s", ps1))
    py_count = len(re.findall(r"(?m)^check\(", py))
    check(f"{name}: Windows PowerShell port preserves all {expected} assertions", ps_count == expected)
    check(f"{name}: CI Python contract retains all {expected} assertions", py_count == expected)
    invokes_python = bool(
        re.search(r"(?im)^\s*(?:&\s*)?(?:python(?:\.exe)?|py(?:\.exe)?)\s+(?:-\w+\s+)*[^\r\n]*\.py(?:\s|$)", ps1)
        or re.search(r"(?im)Get-Command\s+python(?:\.exe)?\b", ps1)
    )
    check(f"{name}: Windows PowerShell gate has no external Python runtime dependency", not invokes_python)
    check(f"{name}: source-text assertions normalize LF and CRLF line endings", 'Replace("`r`n", "`n")' in ps1 and 'Replace("`r", "`n")' in ps1)
    check(f"{name}: Windows build calls the native PowerShell port", f"{name}.ps1" in batch)
    check(f"{name}: GitHub Actions still runs the Python contract", f"python3 tests/{name}.py" in read(ROOT / ".github/workflows/android-phone-build.yml"))

portability_ps = read(ROOT / "scripts" / "check-windows-preflight-portability.ps1")
check("Windows batch runs the package/path/Python-independence guard before feature checks", "check-windows-preflight-portability.ps1" in batch and batch.find("check-windows-preflight-portability.ps1") < batch.find("check-0.10.80-r4.11-live-vod-ux.ps1"))
check("PowerShell portability guard scans every project PowerShell script for python/python3/py launches", "Get-ChildItem -LiteralPath $root -Recurse -File -Filter '*.ps1'" in portability_ps and "pythonExecutions" in portability_ps and "python(?:3" in portability_ps)
check("R4.12 historical version assertion no longer advertises obsolete versionCode 176", "versionCode to 176" not in read(ROOT / "tests" / "check-0.10.80-r4.12-feature-preservation.py"))
check("Windows preflight retains current release identity 0.10.86 / 181", 'versionName = "0.10.86"' in read(ROOT / "app" / "build.gradle.kts") and "versionCode = 181" in read(ROOT / "app" / "build.gradle.kts"))

r493_ps = read(ROOT / "tests" / "check-0.10.80-r4.9.3-lint-fixes.ps1")
r493_py = read(ROOT / "tests" / "check-0.10.80-r4.9.3-lint-fixes.py")
check("R4.9.3 Android Lint PowerShell gate checks its actual .80 batch filename", "check-0\\.10\\.80-r4\\.9\\.3-lint-fixes\\.ps1" in r493_ps and "check-0\\.10\\.84-r4\\.9\\.3-lint-fixes" not in r493_ps)
check("R4.9.3 Android Lint PowerShell gate checks the actual CI Python filename", "python3 tests/check-0\\.10\\.80-r4\\.9\\.3-lint-fixes\\.py" in r493_ps and "check-0\\.10\\.84-r4\\.9\\.3-lint-fixes" not in r493_ps and "python3 tests/check-0.10.80-r4.9.3-lint-fixes.py" in read(ROOT / ".github" / "workflows" / "android-phone-build.yml"))
check("R4.9.3 Python regression validates its PowerShell and CI gate wiring", "check-0.10.80-r4.9.3-lint-fixes.ps1" in r493_py and "python3 tests/check-0.10.80-r4.9.3-lint-fixes.py" in r493_py)

# Keep every standalone test file visible to CI.  New regression files must
# be picked up automatically rather than relying on a hand-maintained list.
workflow_text = read(ROOT / ".github" / "workflows" / "android-phone-build.yml")
python_scripts = sorted((ROOT / "tests").glob("*.py"))
missing_python_scripts = [p.name for p in python_scripts if f"python3 tests/{p.name}" not in workflow_text]
check("Every Python regression script is directly invoked by CI", bool(python_scripts) and not missing_python_scripts)

shell_runners = sorted((ROOT / "tests").glob("run-*.sh"))
missing_shell_runners = [p.name for p in shell_runners if f"bash tests/{p.name}" not in workflow_text]
check("Every Kotlin/JVM shell runner is invoked by CI", bool(shell_runners) and not missing_shell_runners)

# Parse each kotlinc argument block independently.  The same source may be
# compiled in two separate commands, but must not be listed twice in one.
duplicate_source_blocks: list[str] = []
for runner in shell_runners:
    lines = read(runner).splitlines()
    block: list[str] = []
    command_number = 0
    for line in lines + ["kotlinc __END__"]:
        if re.search(r"\bkotlinc\b", line):
            if block:
                paths = re.findall(r"[\"'](?:\$HERE|\$ROOT)/([^\"']+\.kt)[\"']", "\n".join(block))
                duplicates = sorted({path for path in paths if paths.count(path) > 1})
                if duplicates:
                    duplicate_source_blocks.append(f"{runner.name} command {command_number}: {', '.join(duplicates)}")
            block = [line]
            command_number += 1
        elif block:
            block.append(line)
            if re.search(r"\s-d\s+\"?\$TMP/", line):
                paths = re.findall(r"[\"'](?:\$HERE|\$ROOT)/([^\"']+\.kt)[\"']", "\n".join(block))
                duplicates = sorted({path for path in paths if paths.count(path) > 1})
                if duplicates:
                    duplicate_source_blocks.append(f"{runner.name} command {command_number}: {', '.join(duplicates)}")
                block = []
check("No Kotlin/JVM runner passes a source file twice to one kotlinc invocation", not duplicate_source_blocks)

signing = read(ROOT / "scripts" / "check-debug-signing-key.ps1")
missing_key_branch = re.search(r"(?s)if\s*\(-not\s*\(Test-Path\s+-LiteralPath\s+\$keyStore\)\)\s*\{(.*?)\n\}", signing)
check("A new laptop without a debug keystore warns and permits Gradle to create the default key", missing_key_branch is not None and "Write-Warning" in missing_key_branch.group(1) and "will generate a local debug key" in missing_key_branch.group(1) and re.search(r"\bexit\s+0\b", missing_key_branch.group(1)) is not None and "Write-Error" not in missing_key_branch.group(1))
check("Existing debug keystores are never deleted or overwritten by the preflight", "Remove-Item" not in signing and "-genkeypair" not in signing)
check("New-key warning explains that in-place updates require the previous signing identity", "will not update an app installed with a different debug key" in signing and "restore the old laptop debug.keystore" in signing)

if duplicate_source_blocks:
    for item in duplicate_source_blocks:
        print("DUPLICATE KOTLIN SOURCE ARGUMENT: " + item)

failed = [name for name, ok in checks if not ok]
for name, ok in checks:
    print(("PASS: " if ok else "FAIL: ") + name)
print(f"Windows preflight portability regression contract: {len(checks)-len(failed)}/{len(checks)} passed")
if failed:
    sys.exit(1)

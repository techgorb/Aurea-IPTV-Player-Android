#!/usr/bin/env python3
"""Guard Windows PowerShell 5.1 and CMD entrypoints against code-page corruption."""
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[1]
checked = []
errors = []
for pattern in ("*.ps1", "*.bat", "*.cmd"):
    for path in ROOT.rglob(pattern):
        if any(part in {".git", "build", ".gradle"} for part in path.parts):
            continue
        raw = path.read_bytes()
        # These scripts intentionally stay ASCII-only: Windows PowerShell 5.1
        # treats UTF-8 without a BOM as the active ANSI code page, while CMD
        # uses the current OEM/ANSI code page. ASCII avoids both ambiguities.
        if any(byte >= 0x80 for byte in raw):
            errors.append(f"{path.relative_to(ROOT)} contains non-ASCII bytes; use ASCII-safe text or a deliberate BOM encoding.")
        checked.append(path)

config = (ROOT / "scripts/check-gradle-build-config.ps1").read_text(encoding="ascii")
if 'JDK {3}; supported runtime range 17-22' not in config or '-f $agp, $gradle, $kotlin, $javaMajor, $media3Version' not in config:
    errors.append("Gradle configuration preflight status line is not using the ASCII-safe explicit Java variable form.")
if r'versionName\s*=\s*"0\.10\.86"' not in config or r'versionCode\s*=\s*181' not in config:
    errors.append("Gradle configuration preflight does not enforce candidate 0.10.86.")

if errors:
    print("FAIL: Windows script encoding audit")
    for error in errors:
        print(" -", error)
    sys.exit(1)
print(f"PASS: {len(checked)} Windows PowerShell/CMD scripts are ASCII-only; candidate 0.10.86 preflight status and release identity are guarded.")

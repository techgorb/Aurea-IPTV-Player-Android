#!/usr/bin/env python3
"""Prevent Android Lint ByteOrderMark failures in app source files."""
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "app/src/main"
checked = 0
errors = []
for path in SOURCE.rglob("*"):
    if not path.is_file() or path.suffix.lower() not in {".kt", ".java", ".xml", ".gradle", ".kts"}:
        continue
    raw = path.read_bytes()
    try:
        decoded = raw.decode("utf-8")
    except UnicodeDecodeError as exc:
        errors.append(f"{path.relative_to(ROOT)} is not valid UTF-8: {exc}")
        continue
    # A real U+FEFF inside a source file is what Android Lint flags. A leading
    # UTF-8 BOM is handled separately by the decoder and is not the issue here.
    if "\ufeff" in decoded:
        errors.append(f"{path.relative_to(ROOT)} contains an embedded U+FEFF character")
    # Also catch the common mojibake spelling if it was copied into source.
    if "ï»¿" in decoded:
        errors.append(f"{path.relative_to(ROOT)} contains mojibake BOM text")
    checked += 1

response_policy = (ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/provider/M3uResponsePolicy.kt").read_text(encoding="utf-8")
preflight = (ROOT / "scripts/check-phone-regressions.ps1").read_text(encoding="ascii")
workflow = (ROOT / ".github/workflows/android-phone-build.yml").read_text(encoding="utf-8")
if "preview.trimStart('\\uFEFF', ' ', '\\t', '\\r', '\\n')" not in response_policy:
    errors.append("M3uResponsePolicy.kt must trim a BOM using an escaped Kotlin char literal, not an embedded BOM byte sequence")
if "IndexOf([char]0xFEFF)" not in preflight:
    errors.append("Windows PowerShell preflight must reject embedded U+FEFF in Kotlin/Java source before Gradle")
if "tests/check-0.10.66-source-encoding-lint.py" not in workflow:
    errors.append("CI must run the embedded BOM regression guard")

if errors:
    print("FAIL: embedded BOM / UTF-8 source audit")
    for error in errors:
        print(" -", error)
    raise SystemExit(1)
print(f"PASS: {checked} Android source/resource files are valid UTF-8 with no embedded BOM or mojibake; M3uResponsePolicy.kt uses an escaped U+FEFF character")

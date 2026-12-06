#!/usr/bin/env python3
"""Regression guard for the exact Kotlin errors reported while compiling 0.10.64."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
parser = (ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/data/DownloadedSubtitleParser.kt").read_text(encoding="utf-8")
client = (ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/data/OpenSubtitlesClient.kt").read_text(encoding="utf-8")
gradle = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")

checks = {
    "Android-compatible JAXP accessExternalDTD property uses its URI string": 'setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "")' in parser,
    "Android-compatible JAXP accessExternalSchema property uses its URI string": 'setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema", "")' in parser,
    "parser does not reference XMLConstants constants absent from Android SDK stubs": "XMLConstants.ACCESS_EXTERNAL_DTD" not in parser and "XMLConstants.ACCESS_EXTERNAL_SCHEMA" not in parser,
    "OpenSubtitles public download method preserves its File return contract": "fun download(context: Context, fileId: Long, contentKey: String): File" in client,
    "shared importer result is unwrapped to the File required by existing caller": 'return SubtitleFileImporter.importBytes(context, bytes, contentKey, "OpenSubtitles").file' in client,
    "release identity is 0.10.86 / code 181": 'versionName = "0.10.86"' in gradle and "versionCode = 181" in gradle,
}
for label, passed in checks.items():
    print(("PASS" if passed else "FAIL") + ": " + label)
failed = [label for label, passed in checks.items() if not passed]
print(f"RESULT: {len(checks) - len(failed)}/{len(checks)} compile-fix contracts passed")
if failed:
    raise SystemExit(1)

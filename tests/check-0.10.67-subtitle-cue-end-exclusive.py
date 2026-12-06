from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
parser = (ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/data/DownloadedSubtitleParser.kt").read_text(encoding="utf-8")
android_test = (ROOT / "app/src/test/java/com/techgorb/iptv/nativeapp/data/DownloadedSubtitleParserTest.kt").read_text(encoding="utf-8")
portable_test = (ROOT / "tests/DownloadedSubtitleParserTest.kt").read_text(encoding="utf-8")
phone_preflight = (ROOT / "scripts/check-phone-regressions.ps1").read_text(encoding="utf-8")
workflow = (ROOT / ".github/workflows/android-phone-build.yml").read_text(encoding="utf-8")

assert "positionMs >= cue.endMs -> low = middle + 1" in parser, "cue lookup must treat endMs as exclusive"
assert "positionMs > cue.endMs -> low = middle + 1" not in parser, "old inclusive-end bug must not return"
assert "cueLookupHonoursGapsAndEndExclusiveTiming" in android_test
assert "positionMs\\s*>=\\s*cue\\.endMs" in phone_preflight, "Windows preflight must enforce the fixed comparison"
assert "check-0.10.67-subtitle-cue-end-exclusive.py" in workflow, "CI must run this boundary regression"
for position in ("1_999L", "2_000L", "2_500L", "3_000L", "3_999L", "4_000L"):
    assert f"cueAt(cues, {position})" in android_test, f"missing Android boundary assertion: {position}"
    assert f"cueAt(boundaryCues, {position})" in portable_test, f"missing standalone boundary assertion: {position}"

print("PASS: subtitle cue intervals are start-inclusive/end-exclusive; exact end, gap, next start, and final-end boundaries are covered in Android and standalone tests")

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
BASE = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/data"
EXPECTED = {
    "OfflineContentStore.kt": ["storageState", "deleteStorage"],
    "OfflineDownloadManager.kt": ["cancel"],
    "OfflineDownloadWorker.kt": ["runDownload", "downloadIntoCache", "saveCacheRecord", "resetCacheAfterChangedSource"],
    "OfflineStorageBudget.kt": ["totalOfflineBytes"],
}

for filename, functions in EXPECTED.items():
    text = (BASE / filename).read_text(encoding="utf-8")
    assert "import androidx.media3.common.util.UnstableApi" in text, filename
    assert "import androidx.annotation.OptIn" in text, filename
    assert "import kotlin.OptIn" not in text, filename
    for function in functions:
        needle = f"@OptIn(UnstableApi::class)\n"
        pos = text.find(needle)
        assert pos >= 0, f"Missing scoped Media3 opt-in in {filename}: {function}"
        # The annotation must immediately precede the target declaration (including visibility/suspend modifiers).
        segment = text[pos + len(needle):pos + len(needle) + 180]
        assert function in segment and "fun " in segment, f"Opt-in is not attached to {function} in {filename}"
        text = text[:pos] + text[pos + len(needle):]

# Do not hide this lint issue by suppressing it or adding a baseline.
for forbidden in ("@Suppress(\"UnsafeOptInUsageError\")", "lint-baseline.xml", "UnsafeOptInUsageError\">\n        <option"):
    for p in (ROOT / "app").rglob("*"):
        if p.is_file() and p.suffix in {".kt", ".xml", ".kts"}:
            assert forbidden not in p.read_text(encoding="utf-8", errors="replace"), f"Forbidden lint bypass in {p}"

print("PASS: all eight Media3 UnstableApi call-site methods have scoped Kotlin opt-ins; no lint suppression/baseline bypass")

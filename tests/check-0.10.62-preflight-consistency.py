from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
app_build = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
worker = (ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/data/OfflineDownloadWorker.kt").read_text(encoding="utf-8")
preflight = (ROOT / "scripts/check-phone-regressions.ps1").read_text(encoding="ascii")
workflow = (ROOT / ".github/workflows/android-phone-build.yml").read_text(encoding="utf-8")

assert 'versionName = "0.10.86"' in app_build and "versionCode = 181" in app_build
expected_rule = r"(?s)var cachedBefore\s*=.*?var retainedBytes\s*=.*?if \(retainedBytes <= 0L && cachedBefore <= 0L"
assert expected_rule in preflight, "Windows preflight no longer matches the mutable Kotlin resume-baseline declarations"
assert "val retainedBytes\\s*=" not in preflight, "Stale immutable retainedBytes expectation was reintroduced"
assert re.search(r"var cachedBefore\s*=.*?var retainedBytes\s*=.*?if \(retainedBytes <= 0L && cachedBefore <= 0L", worker, re.S)
assert worker.index("var cachedBefore =") < worker.index("var retainedBytes =") < worker.index("if (retainedBytes <= 0L && cachedBefore <= 0L")
assert 'tests/check-0.10.62-preflight-consistency.py' in workflow
assert 'tests/check-0.10.62-subtitle-decoder-regressions.py' in workflow
assert 'tests/check-0.10.64-subtitles-local-formats-playback.py' in workflow
assert 'tests/run-xtream-m3u-export-variant-tests.sh' in workflow
print("PASS: 0.10.86 / 181 identity, PowerShell/Kotlin resume-declaration parity and CI regression wiring")

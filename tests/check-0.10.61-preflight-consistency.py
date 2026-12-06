from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
worker = (ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/data/OfflineDownloadWorker.kt").read_text(encoding="utf-8")
preflight = (ROOT / "scripts/check-phone-regressions.ps1").read_text(encoding="utf-8")

# PowerShell's (?s) option is .NET singleline mode. This equivalent expression
# proves that the rule in the Windows preflight matches the current Kotlin source.
expected_rule = r"(?s)var cachedBefore\s*=.*?var retainedBytes\s*=.*?if \(retainedBytes <= 0L && cachedBefore <= 0L"
assert expected_rule in preflight, "Windows preflight must expect both mutable var declarations, not val retainedBytes"
assert "val retainedBytes\\s*=" not in preflight, "Stale immutable declaration check remains in Windows preflight"
assert re.search(r"var cachedBefore\s*=.*?var retainedBytes\s*=.*?if \(retainedBytes <= 0L && cachedBefore <= 0L", worker, re.S), "Current worker declarations do not satisfy the preflight ordering contract"
assert worker.index("var cachedBefore =") < worker.index("var retainedBytes =") < worker.index("if (retainedBytes <= 0L && cachedBefore <= 0L")

print("PASS: Windows PowerShell preflight expects the same mutable resume-baseline declarations as Kotlin and its regex matches the actual worker in declaration/use order.")

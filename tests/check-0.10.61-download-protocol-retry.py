from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"
worker = (SRC / "data/OfflineDownloadWorker.kt").read_text()
manager = (SRC / "data/OfflineDownloadManager.kt").read_text()
gradle = (ROOT / "app/build.gradle.kts").read_text()

checks = {
    "the partial-byte baseline is mutable so the failure handler can refresh it": "var retainedBytes = partialFile.takeIf" in worker,
    "the progressive-transfer catch refreshes actual partial-file length before fallback decisions": worker.index("retainedBytes = partialFile.takeIf", worker.index("catch (fileError: Exception)")) < worker.index("if (retainedBytes > 0L && !fallbackHasValidator)", worker.index("catch (fileError: Exception)")),
    "truncated HTTP responses are identified through the full cause chain": "causes.any { it is java.net.ProtocolException }" in worker and "unexpected end of stream" in worker,
    "truncated responses are not immediately replayed through Media3": "if (isTruncatedTransfer(error)) return false" in worker,
    "rate-limit and transient 5xx responses do not trigger immediate Media3 re-requests": "if (httpStatus in setOf(429, 500, 502, 503, 504, 509)) return false" in worker,
    "the truncated partial is retained for a WorkManager retry": "partialPreserved=true" in worker and "nextAttempt=workmanager_retry" in worker,
    "Media3 response-code text is parsed, including HTTP 509": r'Response code:\\s*)(\\d{3})' in worker and "504, 509" in worker,
    "HTTP 509 retry uses WorkManager exponential backoff": ".setBackoffCriteria(androidx.work.BackoffPolicy.EXPONENTIAL, 30" in manager,
    "release identity is 0.10.86 / code 181": 'versionName = "0.10.86"' in gradle and "versionCode = 181" in gradle,
}
for label, passed in checks.items():
    print(("PASS" if passed else "FAIL") + ": " + label)
if not all(checks.values()):
    raise SystemExit(1)

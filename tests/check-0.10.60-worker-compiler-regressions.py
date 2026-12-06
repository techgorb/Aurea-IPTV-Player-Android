#!/usr/bin/env python3
"""Regression guards for the three Kotlin compiler errors found in the 0.10.58 Windows build.

These are source/ordering checks, not a replacement for compileDebugKotlin.
"""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
worker_path = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/data/OfflineDownloadWorker.kt"
worker = worker_path.read_text(encoding="utf-8")
gradle = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")

# Error 1: CoroutineWorker's onStopped() is final. Persist stop state from doWork cancellation.
assert "override fun onStopped()" not in worker
assert "private fun persistStoppedProgress()" in worker
assert "catch (cancel: CancellationException)" in worker
assert "runCatching { persistStoppedProgress() }" in worker
assert 'stage = "worker_stopped"' in worker
assert "speedBytesPerSecond = 0L, etaSeconds = -1L" in worker

# The mutex must only be unlocked after a successful cancellable lock acquisition.
assert "var downloadLockAcquired = false" in worker
assert "DOWNLOAD_MUTEX.lock()\n            downloadLockAcquired = true\n            return runDownload()" in worker
assert "finally {\n            if (downloadLockAcquired) DOWNLOAD_MUTEX.unlock()" in worker

# Errors 2/3: both resume baselines must be declared before the stale notice condition.
first_use = worker.index("if (retainedBytes <= 0L && cachedBefore <= 0L")
assert worker.index("var cachedBefore =") < first_use
assert worker.index("var retainedBytes =") < first_use
assert worker.index("val previousProgress =") < worker.index("var cachedBefore =")

# The actual declaration/use order is guarded, not merely token presence.
assert worker.count("var retainedBytes =") == 1
assert worker.count("var cachedBefore =") == 1
assert 'versionName = "0.10.86"' in gradle and "versionCode = 181" in gradle

# Keep the KGP 2.2 compiler DSL warning-free in the module build script.
assert "jvmTarget.set(JvmTarget.JVM_17)" in gradle and "kotlinOptions" not in gradle

print("PASS: 0.10.68 worker compile regressions — final onStopped override removed, cancellation checkpoint retained, mutex released safely, resume baselines declared before use and mutable for failure-time refresh, and Kotlin compilerOptions migrated.")
print("NOT VERIFIED: Android compileDebugKotlin, Android Lint, unit tests or APK assembly; run the Windows release build to confirm these against the installed Android toolchain.")

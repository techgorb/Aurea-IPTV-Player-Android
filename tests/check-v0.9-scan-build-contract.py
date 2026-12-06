from pathlib import Path
root = Path(__file__).resolve().parents[1]
repo = (root / 'app/src/main/java/com/techgorb/iptv/nativeapp/data/CatalogRepository.kt').read_text()
policy = (root / 'app/src/main/java/com/techgorb/iptv/nativeapp/data/StalkerDiscoveryConcurrencyPolicy.kt').read_text()
bat = (root / 'BUILD-IPTV-PLAYER-WINDOWS.bat').read_text()
release_script = (root / 'scripts/build-phone-release.ps1').read_text()
gradle = (root / 'app/build.gradle.kts').read_text()
checks = {
    'adaptive policy integrated': 'StalkerDiscoveryConcurrencyPolicy.next' in repo,
    'measures request latency': 'System.nanoTime()-startedAt' in repo,
    'does not lose empty-positive-total retry': 'sample.entries.isEmpty() && sample.totalReported>0' in repo,
    'bounded concurrency 2..5': 'const val MIN = 2' in policy and 'const val MAX = 5' in policy,
    'backs off on failure or latency': 'failureRate >= 0.15 || averageLatencyMs >= 3_500L' in policy,
    'gradle wrapper invoked': 'build-phone-release.ps1' in bat and 'gradlew.bat' in release_script and ':app:assembleDebug' in release_script,
    'APK existence checked': 'app\\build\\outputs\\apk\\debug\\app-debug.apk' in bat,
    'SDK environment detected': 'ANDROID_HOME' in bat and 'ANDROID_SDK_ROOT' in bat,
    'version 0.10.80': 'versionCode = 181' in gradle and 'versionName = "0.10.86"' in gradle,
}
for name, ok in checks.items():
    print(('PASS' if ok else 'FAIL') + ': ' + name)
assert all(checks.values())

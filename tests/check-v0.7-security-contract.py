#!/usr/bin/env python3
from pathlib import Path
root = Path(__file__).resolve().parents[1]
prefs = (root/'app/src/main/java/com/techgorb/iptv/nativeapp/security/SecurityPrefs.kt').read_text()
gate = (root/'app/src/main/java/com/techgorb/iptv/nativeapp/security/LockGateApplication.kt').read_text()
lock = (root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/AppLockActivity.kt').read_text()
settings = (root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileSecurityActivity.kt').read_text()
manifest = (root/'app/src/main/AndroidManifest.xml').read_text()
gradle = (root/'app/build.gradle.kts').read_text()
checks = {
    'PINs use PBKDF2-HMAC-SHA256 with random salt': 'PBKDF2WithHmacSHA256' in prefs and 'SecureRandom()' in prefs,
    'PIN comparison is constant-time': 'MessageDigest.isEqual' in prefs,
    'PIN character arrays are cleared': "candidate.fill('\\u0000')" in prefs and "pin.fill('\\u0000')" in prefs,
    'five failures trigger timed lockout': 'count >= 5' in prefs and '30_000L' in prefs,
    'app-wide lifecycle gate is registered': 'registerActivityLifecycleCallbacks(this)' in gate,
    'all configured idle timeout values are offered': all(x in settings for x in ['30_000L','60_000L','300_000L','900_000L','1_800_000L']),
    'biometric prompt requires strong biometric': 'BIOMETRIC_STRONG' in lock and 'BiometricPrompt' in lock,
    'recent-app preview privacy can be toggled': 'setHideRecentPreviews' in settings and 'FLAG_SECURE' in gate,
    'app lock consumes Back through OnBackPressedDispatcher': 'onBackPressedDispatcher.addCallback(this' in lock and 'override fun handleOnBackPressed()' in lock and 'override fun onBackPressed()' not in lock,
    'security activities are non-exported': '.ui.AppLockActivity" android:exported="false"' in manifest and '.ui.MobileSecurityActivity" android:exported="false"' in manifest,
    'application lifecycle gate is configured': 'android:name=".security.LockGateApplication"' in manifest,
    'biometric dependency declared': 'androidx.biometric:biometric:1.1.0' in gradle,
    'catalogue regression fixture retained': (root/'tests/CatalogCountPresentationTest.kt').exists() and (root/'tests/StalkerVodPagingRegressionTest.kt').exists(),
}
for label, ok in checks.items(): print(('PASS' if ok else 'FAIL') + ': ' + label)
if not all(checks.values()): raise SystemExit(1)

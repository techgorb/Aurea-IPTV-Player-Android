# Validation - AUREA IPTV Player 0.10.86 / R4.19.6

## Scope

R4.19.6 changes the local build orchestration only. The app runtime source, Android resources, manifest, Gradle dependencies and app identity are unchanged from R4.19.5.

## Direct build policy verified

- `BUILD-IPTV-PLAYER-WINDOWS.bat` no longer calls any `tests\*.ps1`, `tests\*.py`, historical `check-*.ps1`, source-import preflight, custom phone-regression script, or Python interpreter.
- The Windows batch performs only essential prerequisites: Java availability, Android SDK Platform 36, Android Build Tools 35.0.0, wrapper files.
- The batch invokes `scripts/build-phone-release.ps1`.
- The PowerShell build script invokes only `clean :app:assembleDebug` through `gradlew.bat`.
- The direct build script does not invoke `testDebugUnitTest`, `lintDebug`, custom Python checks, or historical PowerShell/Python regression contracts.
- `assembleDebug` performs Kotlin/Java compilation, Android resource processing, manifest merging, dexing, packaging and debug signing as Gradle task dependencies.
- The script deletes stale APKs, captures Gradle output to `build-output.txt`, propagates the Gradle exit code, removes failed candidates and checks for a non-empty APK.
- The Windows batch verifies the generated APK signature with SDK Build Tools `apksigner.bat`.
- The GitHub Actions workflow now invokes the same direct Gradle command and uploads the APK. It does not invoke historical regression scripts.
- Historical root `tests/` files remain in the project as developer reference material only. They are not part of the local build path or CI workflow.

## Package/source consistency

- App identity: applicationId `com.techgorb.iptvplayer.native`, versionName `0.10.86`, versionCode `181`.
- Gradle wrapper JAR is present and exceeds 30 KB.
- Direct build command: `gradlew.bat --no-daemon --console=plain --stacktrace clean :app:assembleDebug`.
- Freshly extracted output ZIP passed archive CRC validation.
- Every regular file in the ZIP matched the freshly extracted copy by SHA-256.
- `app/` runtime source tree is byte-for-byte identical to the R4.19.5 baseline.
- No PCAP/PCAPNG files or TiviMate runtime identity are added.

## Not run / not claimed

The actual Android Gradle build was not executable in this environment: Gradle 8.11.1 is not cached and `services.gradle.org` DNS/network access is unavailable; Android SDK Platform 36 and `android.jar` are not installed here. Windows PowerShell is also unavailable. Therefore, no successful Android compile, APK assembly or signing is claimed for this environment. The user must run the direct build on the Windows laptop to produce and verify the APK.

R4.19.6 intentionally does not run Android unit tests or Android Lint. These were removed from the simplified build path at the user's request. A successful build certifies the `assembleDebug` compile/resource/package task graph only; it does not certify lint, unit-test or device/provider behaviour.

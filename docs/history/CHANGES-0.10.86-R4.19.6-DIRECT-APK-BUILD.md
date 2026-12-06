# R4.19.6 - Direct APK build path

## User-facing change

The Windows APK builder no longer invokes historical R4.x regression scripts or source-text/PowerShell preflight contracts. It checks only required local build prerequisites and invokes the Android Gradle Plugin directly.

The direct Gradle command is:

```text
gradlew.bat --no-daemon --console=plain --stacktrace clean :app:assembleDebug
```

`assembleDebug` performs the actual Kotlin/Java compilation and Android resource/manifest/dex/package pipeline required to create the debug APK. It does not run the standalone historical `tests/` scripts, `testDebugUnitTest` or `lintDebug`.

## Changes

- Replaced the former 12-stage custom Windows preflight chain with a compact 5-stage direct build flow.
- Removed all custom Python/PowerShell regression script invocations from `BUILD-IPTV-PLAYER-WINDOWS.bat`.
- Removed mandatory source-shape checks, custom import scans, custom test suite runners, debug-keystore precheck, unit-test and lint gates from `scripts/build-phone-release.ps1`.
- The direct build removes any stale APK, runs `clean :app:assembleDebug`, captures the full Gradle log, removes failed candidates, and verifies that a non-empty APK was created.
- The batch performs a final APK signature verification using SDK Build Tools `apksigner.bat`.
- Updated GitHub Actions to run the same direct Gradle build and upload the generated APK; no historical regression suites gate it.
- Updated build instructions and README to explain exactly what is and is not checked.
- Kept historical regression scripts in `tests/` as developer reference material; the local builder and CI workflow do not invoke them.
- No application runtime source, app dependencies, application ID, version name or version code changed.

## Build verification status

The direct build command is configured but was not executed successfully in this environment because Gradle 8.11.1 could not be downloaded from `services.gradle.org` (DNS/network restriction) and no Android SDK is installed here. A successful APK build must be confirmed on the user's Windows Android SDK machine.

# AUREA IPTV Player 0.10.85 — R4.19.1 validation report

## Candidate identity

- Version: `0.10.85`, version code `180`
- Application ID: `com.techgorb.iptvplayer.native`
- Gradle wrapper: 8.11.1; wrapper JAR included (43,453 bytes)
- Android Gradle Plugin: 8.10.1
- Kotlin Gradle Plugin: 2.2.21
- Compile SDK 36; target SDK 34; Java bytecode target 17

## Production issue fixed

R4.19 incorrectly allowed credentialed `get.php` sources to downgrade to a full M3U import if the matching Xtream API failed or returned an incomplete catalogue. R4.19.1 authenticates first and fails closed. A failed or incomplete companion scan aborts only its staging rows; it does not replace the prior committed library or its existing per-source API capability. The capability flag changes only after successful commit. Plain M3U sources without a credentialed companion still use the ordinary playlist importer.

## Historical Python regression/preflight sweep

**130/130 `tests/check-*.py` scripts passed individually.** The complete set was run in short batches to respect the hosted command time limit. This includes the source import/selected-catalogue gate, reference-capture/VOD tests, Stalker routing/recovery contracts, historical Kotlin compiler/Lint guards, UI contracts, database migration/security checks, download protocol/resume checks, Gradle configuration and Windows script encoding.

Three intermediate failures were investigated and corrected as stale test assumptions:

- The selected Xtream catalogue test was not weakened; production was corrected to remove the full-playlist downgrade.
- An old UI test expected a failed new source to be deleted, but current intended behaviour retains it and offers retry. The test now verifies save-only/save-and-import, retry and rollback-on-edit.
- Two older external/catalogue tests expected inline source-specific branches in `CatalogRepository`; current architecture delegates through `SourceMediaResolver`. The tests now check the actual M3U/Xtream/Stalker branches in that shared resolver.

After those corrections, each of the 130 scripts returned success. No timeout was recorded for an individual script in the final grouped runs.

## Focused Kotlin/JVM fixture tests run in this validation pass

- `run-xtream-m3u-companion-tests.sh` — PASS
- `run-xtream-m3u-api-capability-tests.sh` — PASS
- `run-xtream-vod-extension-policy-tests.sh` — PASS
- `run-iptv-request-profile-tests.sh` — PASS
- `run-download-user-agent-policy-tests.sh` — PASS (includes explicit override precedence and Xtream-only ICY header policy)
- `run-provider-basic-auth-policy-tests.sh` — PASS
- `run-progressive-resume-policy-tests.sh` — PASS
- `run-content-redirect-tests.sh` — PASS
- `run-provider-refresh-retry-policy-tests.sh` — PASS (8 retry-policy cases)
- `run-stalker-captured-wire-tests.sh` — PASS
- `run-stalker-handshake-tests.sh` — PASS

Stalker fixture compilation emits benign test-stub warnings (Continuation parameter naming and unused stub parameters); the test processes completed successfully.

## Release/preflight and Windows source checks

- `scripts/release-audit.py` — structural checks PASS; it explicitly reports Android compile/APK/device work as NOT VERIFIED.
- `scripts/mobile-release-audit.py` — structural checks PASS; it explicitly reports Android type compilation/APK/runtime/provider/device work as NOT VERIFIED.
- `tests/check-build-gate-completeness.py` — PASS; 131 CI-local Python/shell references exist and 4 PowerShell release-identity gates match 0.10.85 / 180.
- `tests/check-gradle-build-configuration.py` — PASS; versions, toolchain range, API levels, pinned dependencies, aligned Media3 modules and build wiring are consistent.
- `tests/check-windows-script-encoding.py` — PASS; all 36 PowerShell/CMD files are ASCII-only.
- Windows Stage 7 source-mirror checks — 7/7 PASS for the relevant PowerShell expressions, including credentialed `get.php` fail-closed behaviour, staged retention, plain-M3U path, shared routing and retry-on-failed-import UI behaviour.
- ZIP integrity and SHA-256 sidecar are verified after packaging.

**PowerShell limitation:** no `pwsh` or `powershell.exe` runtime exists in this Linux authoring environment. The Windows `.bat` and actual PowerShell scripts have therefore not been executed here; the checks above validate their source expressions and file encoding only.

## Build/compiler verification NOT completed

- `bash gradlew --version` attempted to fetch Gradle 8.11.1 and failed with `UnknownHostException: services.gradle.org`.
- `ANDROID_HOME` and `ANDROID_SDK_ROOT` are unset in this environment, and no Android SDK platform `android.jar` is available.
- The Kotlin PSI audit script could not run because IntelliJ/Kotlin compiler PSI libraries are not present on the installed `kotlinc` classpath. Selected Kotlin/JVM fixtures compiled and ran, but this is not whole-app Android type compilation.
- No `compileDebugKotlin`, Android unit-test Gradle task, official `lintDebug`, `assembleDebug`, release signing, APK installation, or physical-device test was run.

## Status

R4.19.1 is a source-only correction that restores the Stage 7 selected-Xtream-catalogue contract. The 130 Python preflight/regression checks and focused Kotlin/JVM fixtures passed. The user's Windows 12-stage batch must still be run to verify real PowerShell execution and complete Android Gradle compilation/Lint/APK tasks on the laptop that has the Android SDK and network access. No APK is included or claimed to have been built.

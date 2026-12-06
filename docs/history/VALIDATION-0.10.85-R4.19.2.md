# AUREA IPTV Player 0.10.85 — R4.19.2 validation report

## Candidate identity

- Application ID: `com.techgorb.iptvplayer.native`
- Version name/code: `0.10.85` / `180`
- Gradle wrapper: 8.11.1; wrapper JAR present (43,453 bytes)
- Android Gradle Plugin: 8.10.1
- Kotlin Gradle Plugin: 2.2.21
- Compile SDK 36; target SDK 34; Java bytecode target 17

## Reported failure and correction

The supplied Windows build output showed that the R4.19.1 PowerShell Stage 7 gate searched `.github/workflows/android-phone-build.yml` for `check-0.10.84-source-import-and-xtream-fallback.py`, while the workflow actually invoked `check-0.10.83-source-import-and-xtream-fallback.py`. The workflow and Windows batch entries were correct; the packaged PowerShell assertion was stale. R4.19.2 corrects the assertion and adds an exact Python guard for the CI/PowerShell/batch filename alignment. The selected-catalogue contract itself was not weakened.

## Python regression and preflight sweep

**130/130 `tests/check*.py` scripts passed.** They were run in bounded batches; the previously slow `check-0.10.42-download-worker-cause-chain.py` passed when rerun individually. The sweep includes the source-import/selected-Xtream catalogue gate, M3U/Xtream companion and VOD rules, reference capture-derived redirect/download checks, Stalker provider contracts, Kotlin compiler and Android Lint historical guards, UI/security/database contracts, release build configuration and Windows gate consistency.

The strengthened `check-0.10.83-source-import-and-xtream-fallback.py` also passed under `python3 -Werror` (13/13), with no Python syntax warnings.

## CI Kotlin/JVM shell runner sweep

**41/41 shell runners referenced by `.github/workflows/android-phone-build.yml` passed.** This includes the M3U/Xtream companion and API capability runners, Xtream detail/extension and path encoding, TiviMate request profiles and captured reference behaviour, progressive download resume, redirect/header policies, provider response/authentication/retry tests, core M3U parsing, VOD pagination/continuation/prefetch, Stalker handshake/catalogue/search/paging/VOD/route/secondary-membership and captured-wire tests, EPG/XMLTV, subtitle parsing/import, playback network/backend, episode ordering, usage ledger, MAC validation and TV focus.

Some pure Kotlin test fixtures emit compiler warnings for unused fake/stub parameters or Continuation parameter naming. Their test processes completed successfully. The duplicate `PlaylistUrls.kt` source argument in the secondary-memberships runner was removed and that runner was rerun successfully without the duplicate-source-root warning.

## Kotlin syntax and release/preflight audits

- Kotlin PSI: 242 application and test Kotlin files parsed without syntax errors. This is syntax validation only, not Android symbol/type compilation.
- `tests/check-build-gate-completeness.py`: PASS; 131 CI-local Python/shell references resolve and release identity gates match 0.10.85 / code 180.
- `tests/check-gradle-build-configuration.py`: PASS; Gradle/AGP/KGP, API levels, bytecode target, pinned dependencies, aligned Media3 modules and CI/batch wiring are consistent.
- `tests/check-windows-script-encoding.py`: PASS; all 36 PowerShell/CMD files are ASCII-only.
- Windows batch audit: all 24 PowerShell `-File` invocations point to existing files; Gradle wrapper JAR and properties are present.
- `scripts/release-audit.py` and `scripts/mobile-release-audit.py`: structural checks PASS; both explicitly mark Android compile/APK/device work as NOT VERIFIED.
- The Stage 7 source-import gate is now aligned with the workflow's actual `.83` filename. The new archive was extracted and the focused preflight, Gradle config and build-gate checks were rerun against the extracted ZIP.

## Android/Windows build verification not completed here

The following were **not run successfully in this authoring environment**:

- Actual Windows batch and PowerShell execution: neither `powershell.exe` nor `pwsh` is installed here.
- Gradle Android compile and type resolution, Android unit tests, official `lintDebug`, `assembleDebug`, APK signing or installation.
- Physical phone/provider testing.

`bash ./gradlew --no-daemon --version` attempted to fetch Gradle 8.11.1 and failed with `UnknownHostException: services.gradle.org`. No Android SDK `android.jar` is installed in this environment (`ANDROID_HOME`/`ANDROID_SDK_ROOT` are unset). Selected pure Kotlin/JVM test runners passing does not replace a complete Android Gradle build.

## New-laptop signing note

Stage 10 deliberately refuses to proceed when `%USERPROFILE%\.android\debug.keystore` is absent. If the candidate must update an AUREA APK already installed on the phone, restore the original debug keystore from the previous laptop and verify its SHA-256 fingerprint matches the prior signing identity. A newly generated key may sign a clean install, but it cannot update an app signed with the old key without uninstalling that app (which may lose local app data).

## Status

R4.19.2 corrects the exact Stage 7 filename mismatch and is source/package validated. The 130 Python regression scripts and 41 CI Kotlin/JVM shell runners passed, and the extracted ZIP passed integrity and focused checks. **This is not an Android-build-verified APK release**: the user's Windows laptop must still run the full 12-stage batch through actual PowerShell, Gradle compilation, official Android Lint and APK assembly/signing. No APK is included or claimed to have been built.

# AUREA R4.13.2 Source Audit

## Files changed from R4.13.1

- `app/src/main/java/com/techgorb/iptv/nativeapp/ui/AureaStyle.kt`
  - Replaced undefined `AQUA` with `TvUi.accent`.
- `app/src/main/java/com/techgorb/iptv/nativeapp/ui/UnifiedPlayerChrome.kt`
  - Converted `0xFF28313A` to `Int` before passing to the shared background helper.
- `tests/check-0.10.80-r4.13.2-kotlin-compile-fixes.py`
- `tests/check-0.10.80-r4.13.2-kotlin-compile-fixes.ps1`
- `BUILD-IPTV-PLAYER-WINDOWS.bat`
  - Executes the new PowerShell regression guard in stage [7/12].
- `.github/workflows/android-phone-build.yml`
  - Executes the corresponding Python guard in CI.
- R4.13.2 change, validation, start and README documentation.

## Compatibility decisions

`TvUi.accent` and `MobileUi.ACCENT` both resolve to Minimal Dark `#83A9C4`; using the TV token in `AureaStyle` is consistent with that style helper's existing dependencies on `TvUi`.

The second correction is a Kotlin numeric-literal type fix only. It preserves the exact ARGB colour value and does not change rendering.

## Build-gate integrity

The mandatory `compileDebugKotlin`, `testDebugUnitTest`, `lintDebug`, and `assembleDebug` gates remain. No Lint baseline, broad `tools:ignore`, `abortOnError=false`, disabled gate or fake success path was introduced.

## Confidence boundary

Source guards and Kotlin PSI parsing passed. Android Gradle type compilation, official Lint, APK assembly, PowerShell stage execution and physical-device testing have not been run in this environment. Do not describe this candidate as a successful build until the Windows 12-stage build reports `BUILD SUCCESSFUL`.

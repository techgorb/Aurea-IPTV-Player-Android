# Validation — AUREA IPTV Player 0.10.80 R4.5

## Release identity

- `versionName`: `0.10.80`
- `versionCode`: `171`
- Archive revision: `R4.5`
- Based on the user's 0.10.80 project as carried forward in R4.4. No application version bump or dependency changes were made.

## Stage [9/12] targeted checks

- `tests/check-opensubtitles-settings.py`: passed.
- `tests/check-0.10.61-opensubtitles-auth-restore.py`: passed.
- `tests/check-opensubtitles-canonical-url.py`: passed.
- `tests/check-v093-subtitle-settings-contract.py`: passed (10/10).
- `tests/check-0.10.68-mobile-settings-refresh-subtitle-ui.py`: passed.
- OpenSubtitles-related navigation/player tests: passed.
- Windows stage-9 PowerShell contract mirrored against the source: 12/12 passed. It verifies encrypted commit/read-back/enable, Done-to-save on both players, compact IME flags, keyboard show/inset repositioning, IO-scoped save, `adjustResize`, one search-button attachment in each backend, settings controls, and version identity.

## Complete source regression suite

All **110/110** top-level `tests/check-*.py` scripts exited successfully when run in four bounded batches (28 + 28 + 28 + 26). No script was counted as passed based on partial output; all 110 returned exit code 0.

Relevant additional results:

- Historical Media3 subtitle Lint opt-in guard: 7/7.
- Historical app-lock/Back navigation regression: passed.
- Historical Media3 AndroidX OptIn guard: passed.
- Kotlin TextView import regression: 4/4.
- Windows stage-7 phone preflight contract: 49/49.
- Unified native UI/player contract: 70/70.
- VLC-first and recovery policy contract: 30/30.
- Build-gate completeness: passed (106 CI-local Python/shell references and four PowerShell release-identity gates).
- Windows PowerShell/CMD script encoding: 21 scripts ASCII-only.
- Android XML/resource parsing: 32 resources parsed successfully.
- ZIP integrity and SHA-256: verified after packaging.

## What was not executed

- Windows PowerShell itself is unavailable in the authoring environment. The real `scripts/check-opensubtitles-settings.ps1` and 12-stage Windows batch were not executed here; their exact source conditions were mirrored by Python checks, and the PowerShell file was statically reviewed.
- Android SDK Platform 36 is unavailable and the Gradle 8.11.1 distribution is not installed. The environment could not resolve `services.gradle.org` to obtain it.
- Consequently, `:app:compileDebugKotlin`, `:app:testDebugUnitTest`, `:app:lintDebug`, `:app:assembleDebug`, APK installation, keyboard rendering, and on-device OpenSubtitles interaction were not run. No APK is included or claimed as built.

Use the Windows 12-stage build gate on the target development machine. Install only after it reports `BUILD SUCCESSFUL`.

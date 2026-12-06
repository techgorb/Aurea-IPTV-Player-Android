# AUREA IPTV Player 0.10.86 — R4.19.5 changes

## Scope

R4.19.5 hardens the Windows release preflight and regression coverage after failures reported from the R4.19.4 build. It is a source/build-test revision only. The Android application source, production Kotlin files, app dependencies, and release identity are unchanged from R4.19.4.

- `versionName`: `0.10.86`
- `versionCode`: `181`
- Application ID: `com.techgorb.iptvplayer.native`

## Windows build and preflight corrections

1. Replaced the R4.11 Live/VOD Windows regression wrapper that invoked Python with a native PowerShell implementation mirroring all 28 CI assertions.
2. Replaced the R4.12 feature-preservation Windows regression wrapper that invoked Python with a native PowerShell implementation mirroring all 29 CI assertions.
3. Normalized LF/CRLF line endings in both PowerShell source-text assertion helpers to avoid checkout/extraction line-ending differences.
4. Corrected the R4.9.3 Android Lint preflight's stale `0.10.84` path checks to the actual `0.10.80` PowerShell and CI Python filenames.
5. Added `scripts/check-windows-preflight-portability.ps1` at the start of Stage 7. It verifies all PowerShell files called by the batch exist and scans every project PowerShell script for external `python`, `python3` or `py` launches.
6. Updated the new-laptop debug signing-key check: a missing old debug keystore is a warning, not an early build failure. An existing keystore is never deleted or overwritten. The warning explains that a newly generated key cannot update an app signed with the previous key.

## Regression and CI coverage corrections

- All 135 `tests/*.py` regression scripts are explicitly referenced by GitHub Actions.
- All 50 `tests/run-*.sh` Kotlin/JVM runner scripts are explicitly referenced by GitHub Actions.
- `tests/check-0.10.86-windows-preflight-portability.py` validates that no Python regression script or Kotlin/JVM runner is omitted from CI, that all 25 Windows PowerShell invocations resolve, that all 12 batch stages are present and ordered, and that Kotlin source files are not repeated within a single `kotlinc` invocation.
- Removed a duplicate `PlaylistUrls.kt` command-line argument from `run-stalker-user-diagnostic-tests.sh`; it had passed but emitted a duplicate source-root warning.

## Runtime impact

No production Android Kotlin or resource code changed. No provider behaviour, media playback, VOD download, UI, signing configuration, or dependency version changed. No APK is included in the source ZIP.

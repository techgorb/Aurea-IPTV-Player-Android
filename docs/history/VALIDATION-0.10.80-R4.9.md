# AUREA IPTV Player 0.10.80 R4.9 — validation report

## Release identity

- Android versionName: `0.10.80`
- Android versionCode: `171`
- Source revision: `R4.9`
- Media3: `1.5.1`
- LibVLC: `3.7.7`
- Complete source project; no APK included

## Regression and static checks passed

- **114/114** `tests/check-*.py` scripts passed individually in segmented batches on the final source tree.
- **R4.9 background / Android Auto / auto-next feature contract:** passed. It checks source/category defaults and overrides, visible-player ownership, service guards, Android Auto library browsing, per-kind transport commands, ten-second seek increments, backup compatibility and cross-season resolver wiring.
- **55/55** phone stage-[7/12] preflight contract checks passed.
- **30/30** VLC-first playback/recovery contracts passed.
- **20/20** dedicated season/episode order and safe cross-season selection assertions passed.
- Full backup contract passed, including new category defaults, overrides and auto-next preference while retaining compatibility with version-1 backups that omit the new fields.
- `scripts/mobile-release-audit.py` passed.
- `scripts/release-audit.py` passed.
- Build-gate completeness passed: 111 CI-local Python/shell references exist, and all four PowerShell release-identity gates match version 0.10.80 / code 171.
- **226** application and test Kotlin files passed Kotlin PSI syntax parsing with zero syntax issues. This is a syntax parse, not Android Kotlin type compilation.
- **34/34** Android XML manifest/resource files parsed successfully.
- **21** Windows PowerShell/CMD files passed the ASCII-only encoding check.
- All 12 Windows batch stage markers and the referenced preflight scripts are present.
- `python3 -m compileall -q tests scripts` passed.
- Media3 session dependency is pinned to 1.5.1 with all other Media3 modules; application release identity is consistent.

## Manual/device validation still required

- Background Live playback while the screen turns off, with each category combination toggled independently.
- Turning one category off while another category is active; confirm the other stream continues.
- Android Auto browse: AUREA → Live source → enabled category → channel; previous/next should change channel within the same category.
- Confirm Live TV does not expose 10-second seek; confirm seekable VOD exposes ±10 seconds.
- Test Android Auto reconnect, Bluetooth media keys, service/process recovery and phone UI handoff.
- Enable auto-next and test the final episode of a season for Xtream and Stalker, including delayed/partial provider responses. Verify M3U companion and plain-M3U limitations.
- Confirm auto-next off, missing next episode, incomplete provider list, category-disabled next episode and network failure all stop safely without duplicate transitions.

## Not run / not certified here

This authoring environment has no Windows PowerShell 5.1, no configured Android SDK Platform 36, and no cached pinned Gradle 8.11.1 distribution. Therefore the following were not run:

- Actual Windows `BUILD-IPTV-PLAYER-WINDOWS.bat` execution.
- Android Gradle `:app:compileDebugKotlin` and Android Java/Kotlin type compilation.
- Gradle Android unit-test task.
- Android `:app:lintDebug`.
- `:app:assembleDebug`, APK signing or installation.
- Samsung phone background-playback tests or real Android Auto head-unit tests.

The source checks do not prove runtime compatibility with every provider, phone power-management policy or car/head-unit. The Windows build must reach all 12 stages and report `BUILD SUCCESSFUL` before installing the APK.

# Validation — AUREA IPTV Player 0.10.80 R4.6

## Release identity

- `versionName`: `0.10.80`
- `versionCode`: `171`
- Archive revision: `R4.6`
- Based on the user's supplied 0.10.80 source carried forward through R4.5.

## User-reported compiler failure addressed

The actual user build failed in `:app:compileDebugKotlin` at `PlaybackRecoveryManager.kt` lines 446 and 535 because `State.cacheKey` was referenced but undeclared. R4.6 declares and propagates this property through `attach()` and every foreground/background owner.

## Targeted checks run in this environment

- New playback-recovery cache-key propagation regression: **13/13 passed**.
- Historical Kotlin compile-fix contract: **9/9 passed**.
- VLC-first / Media3 recovery / background / encrypted-cache policy: **30/30 passed**.
- Windows stage [7/12] phone preflight source contract: **49/49 passed**.
- Release-gate completeness: passed; **107** CI-local Python/shell references and four PowerShell release identity gates were found.
- Gradle/Kotlin/JDK/Media3 configuration audit: passed.
- Download-resume / HEVC / subtitle contract: **22/22 passed**.
- Native UI / unified player / cross-engine controls contract: **70/70 passed**.
- Automatic playback management: **32/32 passed**.
- All 32 Android XML resources parsed successfully (covered by the OTT UI contract).
- Windows PowerShell/CMD source scripts remain ASCII-only (21 scripts in the R4.5 baseline; the edited stage-7 script was rechecked separately as ASCII-only).
- Source ZIP CRC and SHA-256 verified after packaging.

A broad run of all 111 Python `check-*.py` scripts was attempted with parallel workers but exceeded the environment's overall command limit after reporting partial progress. It is **not** counted as a complete R4.6 suite pass. The directly relevant tests listed above completed successfully.

## What was not executed

- Windows PowerShell and the user's 12-stage batch were not executed in this Linux authoring environment.
- Android Gradle compilation, Android unit tests, Android Lint and APK assembly were not executed. The Android SDK Platform 36 and a local Gradle 8.11.1 distribution are not installed here; prior wrapper attempts cannot download the Gradle distribution in this network-restricted environment.
- No APK is included and no Android build success is claimed.

## Required verification on the user's Windows machine

Extract this complete ZIP into a new folder and run `BUILD-IPTV-PLAYER-WINDOWS.bat`. Verify that stage [7/12] passes and then confirm:

1. `:app:compileDebugKotlin`
2. `:app:testDebugUnitTest`
3. `:app:lintDebug`
4. `:app:assembleDebug`

The `ndk.dir` notice in the supplied log is not the cause of the failure when the SDK's configured NDK and `llvm-strip` are successfully found. The R4.6 source specifically addresses the two unresolved Kotlin references.

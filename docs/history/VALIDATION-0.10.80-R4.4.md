# AUREA IPTV Player 0.10.80 R4.4 — validation report

## Release identity

- `versionName`: `0.10.80`
- `versionCode`: `171`
- R4.4 is a source-package revision, not a new app version.
- LibVLC `3.7.7`; Media3 `1.5.1`; Gradle wrapper `8.11.1`; Android Gradle Plugin `8.10.1`; Kotlin Gradle Plugin `2.2.21`; compileSdk `36`; targetSdk `34`; minSdk `29`; JVM target `17`.

## Regression results

All 110 top-level `tests/check-*.py` scripts passed when run individually in four bounded batches (28 + 28 + 28 + 26). The bounded batches avoid the authoring runner's outer execution limit; each script returned exit code zero.

Key focused contracts:

- Deep VLC-first / Media3 decoder / background / encrypted CACHE policy: **30/30**.
- Windows phone-preflight source and regex contract: **49/49**.
- Automatic playback management: **32/32**.
- LibVLC fallback and engine handoff: **29/29**.
- UI, unified player, gesture and resource contracts: **70/70**.
- Download resume / HEVC / subtitle contract: **22/22**.
- Subtitle decoder and local-format playback contracts: **21/21** each.
- Historical consolidated fixes: **34/34**.
- Subtitle AndroidX Media3 opt-in contract: **7/7**.
- Kotlin `TextView` import regression: **4/4**.
- Player performance/background isolation: **26/26**.
- Build-gate completeness: **106 CI-local Python/shell references and 4 release identity checks**.
- Windows script encoding: **21 PowerShell/CMD scripts ASCII-only**.
- Android source/resource encoding: **169 files valid UTF-8 with no embedded BOM or mojibake**.
- Android XML resources: **32 parsed successfully**.
- Python regression sources: `python -W error::SyntaxWarning -m compileall -q tests` passed.

The stage-7 Windows source checks were mirrored by Python tests, including their actual regex patterns. The old opaque VLC-first aggregate error is absent; individual failures now identify the exact missing source contract.

## Deep recovery review

- Ordinary eligible foreground playback launches LibVLC before building the Media3 path.
- Primary VLC startup/playback failures return to Media3 for the same item and preserve position/speed/track hints.
- Media3 decoding errors try the alternate decoder order before final compatibility fallback.
- The known `0x80001019` unsupported-setting path uses software-first retry rather than repeating the known-bad hardware setting.
- Background-only Media3 sessions can perform the alternate-decoder rebuild from the foreground service when the Activity is no longer alive. Replacement retains position, speed, track-selection parameters, URL, offline/cache ID and session ownership.
- If a foreground Activity handles the retry first, the service rechecks the runtime owner before replacing anything; stale service callbacks cannot replace a newer player.
- Encrypted CACHE retry remains cache-only and cannot fall back to network/provider access or VLC.
- A successful alternate Live TV URL clears the pending decoder preference and updates the process-wide retained URL.
- `PlaybackKeepAliveService.refresh()` does not start a foreground service when background playback is disabled for the active content kind.

## Historical Lint/compiler protections rechecked

The source regressions continue to protect the previously reported Media3 `UnsafeOptInUsageError` / explicit AndroidX `OptIn` usage, `MissingSuperCall` back-navigation fix, Leanback phone-manifest fix, embedded-BOM correction, `MobileSettingsActivity` `TextView` import, subtitle `UnstableApi` opt-in, and the existing Windows preflight compiler guards. No Lint baseline, blanket suppression or `abortOnError=false` workaround was added.

## Not run in this environment

- Windows PowerShell execution of `BUILD-IPTV-PLAYER-WINDOWS.bat` and the live stage [7/12] script.
- Android Gradle `:app:compileDebugKotlin`, `:app:testDebugUnitTest`, `:app:lintDebug` or `:app:assembleDebug`.
- Samsung S25 playback tests, including screen-off/background decoder recovery, cache-only decoder recovery, Live TV format switching, and actual button/gesture interaction.

The authoring environment does not have Windows PowerShell or Android SDK Platform 36. Gradle 8.11.1 could not be downloaded because the environment could not resolve `services.gradle.org`. A standalone `kotlinc` syntax probe had no parser diagnostics but could not compile Android/Media3 types because their classpath was unavailable; it is not counted as a Kotlin build.

**Do not treat these source tests as a clean Android Gradle build or a tested APK.** The user's Windows 12-stage build remains the required release gate.

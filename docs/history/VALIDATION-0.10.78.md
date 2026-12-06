# AUREA IPTV Player 0.10.78 — playback and build audit

**Candidate:** `0.10.78` / **versionCode:** `169`  
**compileSdk:** 36 · **targetSdk:** 34 · **minSdk:** 29  
**Gradle:** 8.11.1 · **AGP:** 8.10.1 · **Kotlin Gradle Plugin:** 2.2.21 · **LibVLC:** 3.7.7  

## User-reported problems addressed

1. **4K HEVC playback lag:** the supplied diagnostics showed Media3 selecting `OMX.google.hevc.decoder` for `video/hevc hvc1.2.4.L153 3840x1600`, followed by `ERROR_CODE_DECODING_FAILED` / `0x80001019`. VLC now requests hardware decoding with `setHWDecoderEnabled(true, true)`, uses SurfaceView output instead of TextureView, and uses 5,000 ms network / 1,500 ms file caching. The actual hardware codec selected and real 4K frame rate still require Samsung S25 testing.
2. **Controls jumping to the top:** the LibVLC control overlay was explicitly anchored to `Gravity.TOP`. It is now anchored to `Gravity.BOTTOM`, consistent with the primary phone player.
3. **Background settings affecting other types:** background preferences remain independently keyed for Live TV, Movies and Series. Session teardown is now scoped to the player identity and content kind; service destruction and delayed MediaSession Stop callbacks are scoped to the exact player; a replacement session of another content type is reattached instead of stopped.

## Build-history protections retained

- Android API 36 / LibVLC 3.7.7 dependency alignment remains in place.
- AGP 8.10.1 and Gradle 8.11.1 remain pinned; targetSdk 34 and minSdk 29 are unchanged.
- The prior `PlaybackRecoveryManager.resolveUrl()` context-scope and `VlcFallbackActivity.speedButton` declaration fixes remain in the source.
- All four Windows release identity guards, the literal-source preflight fix, compiler-fix regression and previous Media3/LibVLC routing tests remain wired.
- No existing player test, download, subtitle handoff or encrypted offline playback path was intentionally removed.

## New regression coverage

`tests/check-0.10.78-player-performance-background-isolation.py` verifies SurfaceView routing, bottom control placement, forced hardware-decoder calls on both VLC media paths, cache values, owner-aware teardown, per-kind preference use, current package identity, CI wiring and Windows preflight wiring.

## Verification limitations

This container has no Android SDK and no configured Gradle distribution, so it cannot run Android Gradle type compilation, Android JUnit, official Android Lint, APK assembly or Samsung S25 playback. In particular, the hardware decoder selected by LibVLC and 4K/HDR performance cannot be verified from source alone. A successful source-level regression audit is not an Android build success.

## Additional hardening

- VLC network cache is now 5,000 ms. This is intended to smooth brief delivery-rate dips on high-bitrate streams and may add some initial buffering; it cannot compensate for a sustained bandwidth deficit or insufficient decoder performance.
- MediaSession callbacks capture their session owner's Player identity. A delayed STOP command checks whether a replacement player has become current and reattaches it instead of stopping the replacement service. An ownerless STOP does not release any global player.
- Updated the existing LibVLC fallback regression and Windows preflight assertions to expect the SurfaceView and forced-hardware-decoder route.

## Latest audit results for the 4K and background fixes

The following focused checks were executed against this exact source tree:

- `check-0.10.78-player-performance-background-isolation.py`: **24/24 passed**.
- `check-0.10.77-vlc-engine-fallback.py`: **28/28 passed**.
- `check-0.10.77-automatic-player-management.py`: **28/28 passed**.
- LibVLC/API 36 compatibility: **19/19 passed**.
- Previously reported Kotlin compiler-fix guards: **9/9 passed**.
- OTT/offline/subtitle contracts: **45/45 passed**.
- Playback-stability contracts: **23/23 passed**.
- Gradle/AGP/Kotlin/JDK/dependency alignment and import audit: **passed**.
- Release-gate completeness: **99/99 CI-local script references resolve; all 4 PowerShell version guards match 0.10.78 / code 169**.
- Windows script encoding: **20/20 scripts passed**.
- General and mobile source release audits: **passed**.

The three modified Kotlin files (`VlcFallbackActivity.kt`, `PlaybackKeepAliveService.kt` and `PlayerBackgroundRuntime.kt`) were also checked with the locally available Kotlin compiler frontend for parser/syntax diagnostics. No parser/syntax diagnostics were reported. The compiler could not type-check them because this container lacks Android, Media3 and LibVLC SDK dependencies; it emitted unresolved dependency references instead. This is not a successful Android compile.

A full top-level Python regression sweep was attempted but exceeded the execution window; it is not counted as passed. The focused checks above were run individually and completed successfully.

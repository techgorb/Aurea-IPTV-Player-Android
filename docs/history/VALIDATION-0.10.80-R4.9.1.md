# AUREA 0.10.80 R4.9.1 — validation report

## Release identity

- Android `versionName`: `0.10.80`
- Android `versionCode`: `171`
- Source revision: `R4.9.1` (PowerShell stage-[7/12] preflight repair)
- Media3: `1.5.1`
- LibVLC: `3.7.7`
- Full Android Studio source project; no APK included

## Reproduced failure and correction

The user-supplied R4.9 stage-[7/12] output contained three preflight failures:

1. The preflight expected the retired `MediaSession(this, "AUREA Playback")` constructor. R4.9 actually uses `MediaLibraryService` / `MediaLibrarySession` and a `Notification.MediaStyle` bound to the session platform token.
2. The preflight expected the service to call `setPlayerUiVisible()`. The Activity/runtime owns that setter; the service reads `isPlayerUiVisible()` to protect visible playback from teardown.
3. The preflight expected `SeasonEpisodeOrder.isAfter()`. The actual resolver uses `nextAfter()`, `nextConsecutiveAfter()` and provider-completeness guards.

The three obsolete assertions were replaced with checks for the actual shipped implementation. No feature code was removed or the gate bypassed.

## Tests completed

- **115/115** `tests/check-*.py` scripts passed individually, including the new PowerShell/source alignment test.
- **58/58** phone stage-[7/12] preflight source-contract checks passed.
- **6/6** R4.9.1 stage-7 alignment assertions passed.
- R4.9 category background / Android Auto / auto-next source contract passed.
- **20/20** dedicated season/episode ordering assertions passed.
- **226** application and test Kotlin files passed Kotlin PSI syntax parsing with zero syntax issues. Syntax parsing is not Android type compilation.
- **34/34** Android XML resources/manifest parsed successfully.
- `python -m compileall -q tests scripts` passed.
- `scripts/mobile-release-audit.py` passed.
- `scripts/release-audit.py` passed.
- Build-gate completeness passed; the new alignment test is in CI.
- **21** Windows PowerShell/CMD/BAT scripts passed the ASCII-only encoding check.
- Windows batch audit found all **12/12** stage markers and all **10** referenced PowerShell scripts; none missing.
- Release identity checked: `0.10.80` / code `171`.
- ZIP CRC/integrity and SHA-256 verified after packaging.

### Additional Kotlin/JVM smoke tests

Passed individually:
- Native model / M3U parser / playlist normalization tests.
- Downloaded subtitle parser (SRT, WebVTT, ASS/SSA, TTML/DFXP, SAMI, SubViewer, SBV, MPL2, LRC, encodings, offsets and malformed-input bounds).
- Playback HTTP/network policy and RTSP routing.
- Progressive resume planning, validator/overlap handling and byte matching.
- Provider response and error-page handling.
- Playlist URL/header parsing.
- Portable backup PBKDF2/AES-GCM round-trip, tamper and wrong-password rejection.
- Cross-season season/episode order tests.

One combined invocation of several unrelated shell smoke scripts exceeded the command time limit; it was not counted as a pass. The focused scripts listed above were subsequently run individually and passed.

## Not run / not certified

The authoring environment does not have Windows PowerShell 5.1, Android SDK Platform 36 or the pinned Gradle 8.11.1 distribution available. Therefore these were **not** run:

- Actual `BUILD-IPTV-PLAYER-WINDOWS.bat` execution on Windows.
- `:app:compileDebugKotlin` Android type compilation.
- Gradle Android unit-test task.
- `:app:lintDebug`.
- `:app:assembleDebug`, APK signing or installation.
- Samsung device background playback or Android Auto head-unit testing.

The Windows build still has to run all 12 stages and report `BUILD SUCCESSFUL` before installation. Source checks and Kotlin PSI do not prove an APK build or device runtime behaviour.

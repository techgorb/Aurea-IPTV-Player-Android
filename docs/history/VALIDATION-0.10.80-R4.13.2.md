# R4.13.2 Validation Report

Date: 27 November 2026

## Exact corrections from the R4.13.1 Windows build log

| User diagnostic | Fix | Source guard |
|---|---|---:|
| `AureaStyle.kt:81:22` unresolved `AQUA` | Uses defined `TvUi.accent` token | PASS |
| `UnifiedPlayerChrome.kt:89:57` Long passed to Int | Explicit `.toInt()` for stroke colour | PASS |

The new R4.13.2 compiler regression contract passes **6/6** checks.

## Regression suite

All **126 Python regression scripts** under `tests/` completed successfully in sequential batches after the two corrections. The new compiler guard is included in this total.

Additional focused checks retained from the candidate:
- R4.13.1 Stage-7 preflight alignment and phone contract
- Minimal Dark native UI and Settings/add-source routes
- Live/VOD layout, shared player chrome and player controls
- TMDB bounded title-variant matching
- OpenSubtitles settings/attachment and offline download flows
- mini-player, playback recovery, background playback and Android Auto contracts
- previous reported Kotlin and Media3 Lint regression guards
- Windows release-gate completeness and script-encoding checks

Kotlin PSI syntax parse using the installed Kotlin 1.9 parser: **139 app source files, zero parser errors**.

## Not verified in this environment

No Android SDK Platform 36, Android Build Tools 35.0.0 or Windows PowerShell is installed here. Therefore this report does NOT claim that the following have passed for R4.13.2:

- Android Gradle `:app:compileDebugKotlin`
- `:app:testDebugUnitTest`
- official Android `:app:lintDebug`
- `:app:assembleDebug`
- Windows PowerShell execution of stage [7/12]
- installation, device playback, background-service behaviour or screen-by-screen screenshot QA

The uploaded R4.13.1 log failed at Kotlin compilation, so it did not reach Android Lint. The previously added Media3/Lint regression guards remain active, but a current official Lint result is still needed. Share the next complete `build-output.txt`; if compilation fails, include every Kotlin diagnostic. If Lint runs and fails, also share `lint-results-debug.txt`.

## Release decision

R4.13.2 is a source correction candidate, not a verified APK. Extract into a fresh folder and run `BUILD-IPTV-PLAYER-WINDOWS.bat`. Install only when all 12 stages report `BUILD SUCCESSFUL`.

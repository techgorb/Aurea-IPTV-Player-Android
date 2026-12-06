# AUREA IPTV Player 0.10.80 — R4.12 validation

## Release identity

- Version name: `0.10.80`
- Version code: `173`

## Passing source-level checks

| Check | Result |
|---|---:|
| R4.12 feature-preservation contract | 29/29 |
| R4.11 Live/VOD interaction contract | 28/28 |
| R4.10 Atlantic Noir UI contract | 26/26 |
| R4.9.3 Lint blocker regression guard | 10/10 |
| R4.9.2 Kotlin compiler regression guard | 12/12 |
| R4.9 background/Android Auto/auto-next source contract | Passed |
| R4.8 player/subtitle/favourite regression | Passed |
| Build-gate completeness | 117 CI-local Python/shell references; 4 PowerShell release-identity gates match 0.10.80 / 173 |
| Gradle/dependency configuration source audit | Passed |
| Phone preflight regression contract | 58/58 |
| Offline download source contract | Passed |
| Windows script encoding | 26 scripts ASCII-only |
| OpenSubtitles settings contract | Passed |
| TMDB matching JVM test script | Passed |
| Kotlin PSI parse | 227 application/test Kotlin files parsed |

These are source-level, script-level, or syntax checks. Kotlin PSI parsing is not Kotlin type compilation; source contracts do not prove runtime correctness.

## Android build status

Not run in this environment. Android SDK/Build Tools and Windows PowerShell are unavailable here. Therefore no claim is made that the Android Gradle Kotlin compile, JVM/Android unit tests, official `lintDebug` or `assembleDebug` passed for R4.12. Run the complete 12-stage `BUILD-IPTV-PLAYER-WINDOWS.bat` on Windows and require `BUILD SUCCESSFUL` before installing.

## Required physical-device checks

See `START-HERE-0.10.80-R4.12.txt` for the checklist. Priorities:

1. Two-provider Live visibility/filtering and per-provider category grouping.
2. Portrait channel preview with horizontally scrolling EPG rail and landscape full-screen channel drawer.
3. Background Live with the exact Live default/category preference enabled; test app navigation, Home/backgrounding, screen off, notification controls and return-to-player.
4. Same background behavior for VOD with Movies/Series permission enabled.
5. TMDB matching on titles wrapped by provider prefixes and suffixes; ensure confidence rejects wrong matches.
6. Compact audio/subtitle sheets, OpenSubtitles search/download and VOD offline download speed/ETA.

The background preference defaults remain OFF. A false Live picker source checkbox only hides that source's Live categories; it does not change Manage Sources or background-play permissions.

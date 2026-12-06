# R4.13.1 Validation Report

Date: 27 November 2026

## Focused Stage [7/12] result

The two user-reported preflight failures have been corrected in source and in the permanent contracts:

1. Shared player chrome / action sheet — the preflight now checks `MobileUi.PANEL_OVERLAY`; Media3 and LibVLC continue to instantiate `UnifiedPlayerChrome` and `PlayerActionSheet`, and the recovery status remains generic (`Connecting…`).
2. Settings landing page — the preflight checks the current Minimal Dark clean-list navigation and all six functional Settings category pages, instead of obsolete R4.8 grid-specific strings.

Additional targeted source-contract simulation: 7/7 pass.

## Python regression suite

All 125 Python regression scripts under `tests/` completed successfully in six sequential batches:

| Test range | Result |
|---|---:|
| 1–20 | 20/20 |
| 21–40 | 20/20 |
| 41–60 | 20/20 |
| 61–80 | 20/20 |
| 81–100 | 20/20 |
| 101–125 | 25/25 |
| **Total** | **125/125** |

Notable focused checks:
- Phone preflight contract: 60/60
- Minimal Dark compatibility: 24/24
- R4.13 native UI contract: 26/26
- OTT UI / unified player / engine / gesture contracts: 70/70
- Live category and IME regression: 11/11
- Consolidated playback/TMDB/offline contracts: 34/34
- R4.12.1 Kotlin compiler-fix source guard: 4/4
- R4.9.3 known Lint-fix guard: 10/10
- Windows script encoding: passed
- Native structure and XML resource check: passed
- Build-gate completeness and Gradle configuration checks: passed

The legacy guards updated in this repair now check the current implementation instead of outdated source spellings. The implementation was not weakened by removing product behaviour checks.

## Not run / not certified

This environment does not have Android SDK platform files, Android build-tools, Windows PowerShell, or a cached Android Gradle toolchain. Therefore R4.13.1 has NOT been verified by an actual Android Gradle build here:

- `:app:compileDebugKotlin` — not run
- `:app:testDebugUnitTest` — not run
- `:app:lintDebug` — not run
- `:app:assembleDebug` — not run
- Device installation/playback/UI screenshot tests — not run
- Windows PowerShell stage [7/12] — source contract verified; actual PowerShell execution not available here

The four Kotlin errors recorded in the R4.12 user build log have source-level fixes and retained regression guards, but a clean Android compiler run still needs confirmation from the Windows build. Earlier Lint fixes are guarded, but no claim is made that the complete official Android Lint report is error-free.

## Release decision

R4.13.1 is a source/preflight repair candidate, not a verified APK. Run `BUILD-IPTV-PLAYER-WINDOWS.bat` from a fresh extraction. Install only after all 12 stages report `BUILD SUCCESSFUL`.

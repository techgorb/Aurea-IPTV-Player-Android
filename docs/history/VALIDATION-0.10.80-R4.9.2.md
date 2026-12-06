# AUREA IPTV Player 0.10.80 R4.9.2 — validation report

## Release identity

- `versionName`: `0.10.80`
- `versionCode`: `171`
- Media3: `1.5.1`
- LibVLC: `3.7.7`
- No dependency upgrade or database migration in this correction.

## Checks completed

- **118/118 Python regression scripts passed individually** across four batches.
  This includes the historical playback, provider, subtitle, download-resume,
  security, backup, database, UI, and Android Auto/auto-next regression contracts.
- **R4.9.2 compiler regression contract: 12/12 passed.** Covers the exact error
  classes in the supplied `:app:compileDebugKotlin` log.
- **R4.9.1 stage-7/source alignment: 8/8 passed**, including verification that
  Windows stage `[7/12]` and CI both run the new compiler guard.
- **Kotlin PSI syntax audit: 226 application/test Kotlin files parsed**, zero PSI
  syntax errors. This checks syntax only; it is not Android type compilation.
- **Android XML: all 34 manifest/resource XML files parsed successfully.**
- `scripts/release-audit.py` passed.
- `scripts/mobile-release-audit.py` passed its source and release-contract checks.
- `tests/check-windows-script-encoding.py` passed; PowerShell/CMD scripts are
  ASCII-only. The batch file remains ASCII with CRLF line endings.
- Targeted JVM/core smoke tests passed for season/episode order (20 assertions),
  native models/provider parsing, playback network policy, playlist URL parsing,
  portable backup crypto, progressive resume, provider responses, subtitle import,
  and the Xtream M3U capability/companion checks.
- ZIP integrity/CRC and SHA-256 were checked after packaging.

## Supplied compiler errors and source corrections

The R4.9.1 build log showed errors in:

- `IptvPlaybackFactory.kt`: seek increment methods called on the wrong object.
- `AutoNextEpisodeResolver.kt`: missing Xtream M3U capability import.
- `CarMediaMetadata.kt`: wrong album metadata builder method (`setAlbum`).
- `MobileAllLibraryActivity.kt` and `MobileLibraryActivity.kt`: Adapter passed where
  Android `Context` was required.
- `MobilePlayerActivity.kt` and `VlcFallbackActivity.kt`: assigning `gravity` to
  generic layout parameters rather than `FrameLayout.LayoutParams`.
- `PlaybackKeepAliveService.kt`: wrong `LibraryResult` package, missing retained
  delegate property, and diagnostic calls with `Exception` where only
  `PlaybackException` was accepted.
- `SettingsBackup.kt`: missing imports for background preferences and `Kind`.

Each category is corrected in the source and covered by the new regression guard.

## Not verified in this environment

- `:app:compileDebugKotlin` on the Android Gradle toolchain.
- `:app:testDebugUnitTest` through Gradle.
- `:app:lintDebug`.
- `:app:assembleDebug` or APK signing/install.
- Windows PowerShell 5.1 execution of the complete 12-stage batch.
- Android phone runtime, Samsung S25 playback, Android Auto head-unit behavior,
  real-provider background playback and cross-season episode playback.

The authoring container does not have Android SDK Platform 36 or Windows PowerShell.
Static source tests and Kotlin PSI parsing do not replace the actual Android Gradle
compiler. The Windows release gate remains mandatory; install only if it finishes
with `BUILD SUCCESSFUL`.

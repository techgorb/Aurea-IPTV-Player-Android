# AUREA IPTV Player 0.10.80 R4.9.2 — Kotlin compiler error correction

R4.9.2 is a source revision of application version `0.10.80`, version code `171`.
It is based on the complete R4.9.1 source and preserves the background playback,
category-specific policy, Media3 media library/Android Auto, one-shot cross-season
auto-next, subtitle, player UX, OpenSubtitles, download-resume, HEVC and historical
compiler/Lint changes.

## Corrections from the supplied Windows compiler output

1. **`IptvPlaybackFactory.kt` — seek increments.** The 10-second backward and
   forward increments are now configured on `ExoPlayer.Builder` before `build()`.
   They are not methods on the built `ExoPlayer` instance in Media3 1.5.1.
2. **`AutoNextEpisodeResolver.kt` — missing dependency import.** Added the import
   for `XtreamM3uApiCapability`, which is used to verify an M3U source's optional
   authenticated Xtream companion.
3. **`CarMediaMetadata.kt` — Media3 builder API.** Changed `setAlbum()` to
   `setAlbumTitle()`. Artwork continues to use `setArtworkUri()`.
4. **`MobileAllLibraryActivity.kt` and `MobileLibraryActivity.kt` — Context type.**
   Replaced `this` (the inner RecyclerView Adapter) with the owning Activity
   receiver when computing the favorite-badge dimensions.
5. **`MobilePlayerActivity.kt` and `VlcFallbackActivity.kt` — layout parameters.**
   Explicitly cast/create `FrameLayout.LayoutParams` before setting `gravity`,
   instead of letting the type collapse to generic `ViewGroup.LayoutParams`.
6. **`PlaybackKeepAliveService.kt` — Media3 session API.** Imported `LibraryResult`
   from `androidx.media3.session` (it is a top-level session class), and made the
   wrapped player delegate a private property so it remains accessible to the
   forwarding methods.
7. **`PlaybackDiagnostics.kt` — exception typing.** `record()` now accepts
   `Throwable?`, allowing the existing recovery paths to report ordinary
   exceptions. Media3 error-code details remain conditional on the error being a
   `PlaybackException`; HTTP status and cause-chain redaction continue to work.
8. **`SettingsBackup.kt` — missing app imports.** Added imports for
   `BackgroundPlaybackPreferences` and `Kind` used by the backwards-compatible
   category preference backup/restore code.

## Regression prevention

- Added `tests/check-0.10.80-r4.9.2-compile-regressions.py` and its Windows
  PowerShell counterpart. They check each compile defect above against the actual
  current source.
- Windows build stage `[7/12]` now runs the PowerShell compile-regression guard.
- GitHub Actions runs the Python equivalent before the Android Gradle tasks.
- The stage-7 source-alignment test verifies the new guard remains wired into both
  Windows and CI.
- Updated `check-phone-ux-regressions.py` to require the corrected Activity
  Context in both library adapters, preventing the old compile bug from being
  reintroduced.

## Dependency and feature scope

No Gradle dependency was added or upgraded. Media3 remains `1.5.1`, LibVLC remains
`3.7.7`, and the application identity remains unchanged. No database migration was
introduced by this correction.

This revision is a complete source project, not a built APK. The actual Android
Kotlin compilation, Android unit tests, Android Lint, APK assembly, installation,
and device/Android Auto checks still require the user's Windows Android SDK.

# AUREA IPTV Player 0.10.78


## 0.10.78 playback and background-isolation corrections

- Changed LibVLC video output from TextureView to SurfaceView to reduce extra composition overhead on high-resolution playback.
- Enabled LibVLC's forced hardware-decoder request for both the primary and alternate-media paths; Media3 remains the automatic recovery path if the primary VLC attempt cannot open the stream.
- Increased VLC network caching to 5,000 ms and file caching to 1,500 ms for more stable high-bitrate playback. These are buffering safeguards, not a guarantee that unsupported HEVC profiles can be decoded.
- Anchored the LibVLC playback control panel to the bottom, matching the normal phone-player control position.
- Added player-identity and content-type-scoped background-session release. A stale foreground-service teardown or a setting change for Movies, Series or Live TV can no longer release a different content type's active player.
- Clarified in Settings that Live TV, Movies and Series background-play switches are independent.
- Added `tests/check-0.10.78-player-performance-background-isolation.py` to CI and the Windows preflight.

The candidate is version `0.10.78` / versionCode `169`. The Android compile, unit-test, official Lint and APK-assembly gates still need to be executed in the Windows Android SDK environment; static source checks do not certify those tasks.

---
**Application ID:** `com.techgorb.iptvplayer.native`  
**Version code:** `169`  
**Android toolchain:** JDK 17, Gradle 8.11.1, AGP 8.10.1, Kotlin Gradle Plugin 2.2.21, compileSdk API 36 (targetSdk 34, minSdk 29).

## Automatic playback compatibility

- LibVLC Android `3.7.7` is the first-choice internal playback engine for ordinary online streams (HTTP, HTTPS, RTSP and RTSPS) and ordinary downloaded files. It provides broad container/codec support without requiring a separate VLC app.
- The viewer sees one standard Play experience. There is no engine selector or prompt to choose a player.
- When LibVLC cannot open or play a stream, AUREA automatically retries through AndroidX Media3 using ExoPlayer. If live playback has multiple known output formats, LibVLC tries those candidates before handing off to Media3.
- The handoff carries the current playback position and saved playback speed; saved downloaded subtitles are attached to LibVLC where available. Media3 restores the title and resume position if LibVLC cannot start.
- The LibVLC player includes in-player audio-track, subtitle-track and playback-speed choices so the first-choice engine does not remove those basic controls.
- Protected encrypted adaptive-cache downloads and sessions with background playback enabled remain on Media3, preserving the existing protected-cache and foreground-service behaviour.
- Media3 retains its own decoder recovery and may still open the internal LibVLC player if a Media3-only session encounters an unsupported container/decoder condition.
- LibVLC does not receive Referer, Origin, Cookie or Authorization headers into its redirect chain. A validated User-Agent may be passed. Providers that require other custom headers can be retried by Media3.
- LibVLC playback pauses when the app is backgrounded and resumes when the app returns to the foreground. It is not attached to the Media3 background media-notification service; background-enabled sessions therefore stay on Media3.
- A 35-second first-start timeout prevents the app from leaving a viewer waiting indefinitely before trying the Media3 path.

## Other carried-forward functionality

The source retains the previous release's provider and catalogue work, including same-account M3U/Xtream companion capability, selected catalogue paging, one-shot Xtream media-extension repair, source refresh handling, playback history/resume, subtitle search/download, offline downloads, and the existing phone navigation and playback controls.

## Validation and limitations

- Added an automatic playback-management regression contract and wired it into CI and the Windows preflight.
- Removed the user-facing preferred-player preference and associated settings UI.
- See `VALIDATION-0.10.78.md` for test results and build limitations.
- This source package is not represented as a verified APK. Android Gradle compilation, Android Lint, APK assembly, install and real Samsung S25/provider testing must still pass on a machine with the required toolchain.


## Windows build-preflight audit correction

- Fixed the `[3/12]` Gradle/toolchain preflight false failure. The master PowerShell gate was applying regex matching to the source text of child PowerShell scripts; it now checks the escaped version-identity guard literals as literal source text.
- The release-gate completeness regression now verifies that all four Windows gates contain active negative-match checks for version `0.10.78` / code `169`, and that the master check uses literal source inspection rather than regex matching against source text.
- Corrected a stale test success-message that printed code `167` even though its assertion now checks `169`.
- Replaced the stale root README that still described version `0.10.73` / code `164` with accurate `0.10.78` phone-build and LibVLC-first documentation.


## LibVLC 3.7.7 compileSdk 36 build correction

- The supplied Gradle log showed `:app:checkDebugAarMetadata` failing because LibVLC 3.7.7 requires `compileSdk 36` or later while this app still compiled against API 35.
- Updated the app to `compileSdk 36`, Android Gradle Plugin 8.10.1 and Gradle 8.11.1. Kotlin Gradle Plugin remains 2.2.21.
- Kept `minSdk 29` and `targetSdk 34` unchanged.
- Updated Windows/PowerShell preflight, CI SDK installation, regression checks and build guides to require Android SDK Platform 36 and Build Tools 35.0.0.
- Added 18 focused API 36/toolchain checks.


## Kotlin compilation corrections from the Windows build log (2026-11-24)

The next user-provided Windows build log advanced to `:app:compileDebugKotlin` and exposed two unresolved-reference errors. Both are fixed in this source package:

- `PlaybackRecoveryManager.resolveUrl()` was a class-level helper but accessed `state.context`, even though the helper had no `state` parameter. The call now passes `state.context` explicitly; the helper accepts `context: Context` and uses that parameter for `XtreamM3uApiCapability.playbackUrl(...)`.
- `VlcFallbackActivity` created and used `speedButton` without declaring it as an Activity property. Added `private lateinit var speedButton: TextView`; `buildPlayerUi()` creates it before `initializeVlc()` is called.
- Updated the Windows phone preflight and all historical Python/source audits that asserted the old `resolveUrl(state.source, ...)` signature.
- Added `tests/check-0.10.77-kotlin-compile-fixes.py` with nine guards for the reported source errors, the caller/helper context contract, property initialization order, CI wiring and Windows gate expectations. Added it to GitHub Actions and the Windows preflight checks for the key declarations.

The application identity remains `0.10.78` / versionCode `169`; this is a source/build correction, not a new feature release.


## 4K and background-session follow-up

- Increased LibVLC network caching to 5,000 ms (file caching remains 1,500 ms) for high-bitrate streams. This can absorb short network-throughput dips; it does not increase the device's decoder throughput.
- Strengthened the foreground service's ownership model: MediaSession callbacks capture the exact ExoPlayer instance they were created for; a delayed Stop command reattaches to a replacement session if a different content type has already become active. Ownerless stop commands no longer release a global player.
- Updated the historical LibVLC fallback regression and Windows preflight from TextureView/preferred hardware decoding to SurfaceView/explicit hardware decoding, matching the new 0.10.78 path.

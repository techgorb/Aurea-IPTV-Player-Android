# Validation — AUREA IPTV Player 0.10.80 R4.8

## Release identity

- `versionName`: `0.10.80`
- `versionCode`: `171`
- Archive/source revision: `R4.8`
- Base: R4.7 complete project

## Checks completed in the authoring environment

- All **113** `tests/check-*.py` Python regression scripts passed individually. Five historical UI assertions were updated to match the intended R4.8 heart buttons and aspect-ratio menu label; the corresponding source behaviour tests then passed.
- New R4.8 feature contract: subtitle settings, timing capability messaging, responsive VOD layout, rotation lock/fullscreen, icon-based aspect-ratio selection, favourite heart/long-press actions and native Settings categories passed.
- Windows phone preflight contract: **49/49 passed**.
- Native OTT/player UI and engine controls contract: **70/70 passed**.
- OpenSubtitles persistence/attachment contract passed: the managed subtitle file is imported once, remains indexed, appears in the VLC menu and is not deleted; Media3 activation keeps the existing MediaItem and uses the independent overlay.
- VLC-first / Media3 fallback and background/encrypted-cache policy: **30/30 passed**.
- Download-resume / HEVC / player-handoff / subtitle appearance contract: **22/22 passed**.
- All **223** application and test Kotlin files parsed successfully using Kotlin PSI. This is a syntax parse, not Android type compilation.
- All **33** Android manifest/resource XML files parsed successfully.
- All **21** Windows PowerShell/CMD source scripts passed the ASCII-only encoding guard.
- CI build-gate completeness passed: 109 CI-local Python/shell references and four PowerShell release-identity gates remained present. The R4.8 player UX test was added to CI and Windows stage [7/12] preflight.
- ZIP CRC/integrity and SHA-256 are generated and verified after packaging.

## Not executed / not certified

- The actual Windows 12-stage batch and PowerShell stages were not executed in this Linux environment.
- Android Gradle `:app:compileDebugKotlin`, Android unit tests, `:app:lintDebug` and `:app:assembleDebug` were not executed because the environment does not have Windows PowerShell, Android SDK Platform 36 or a ready Gradle 8.11.1 distribution.
- No APK was produced or device-tested. No Android build success is claimed.
- Samsung S25 verification remains required for portrait/landscape transitions, rotation lock, fullscreen button placement, subtitle sync on both backends, LibVLC subtitle styling reload, heart hit targets and Settings visual layout.

## Known subtitle capability boundary

- LibVLC supports subtitle delay for the selected embedded or downloaded subtitle through its subtitle-delay API.
- Media3's current embedded track selection path does not expose a subtitle-delay setting. Imported/downloaded subtitles use the independent caption overlay and can be offset.
- VLC subtitle font/colour options are set when media is created and therefore take effect after media reload. Media3 subtitle styles update on the current renderer/overlay.

## Required Windows release check

Extract the full source ZIP into a new clean directory and run `BUILD-IPTV-PLAYER-WINDOWS.bat`. Install only after all twelve stages and the actual Gradle gates complete successfully:

1. `:app:compileDebugKotlin`
2. Android unit tests
3. `:app:lintDebug`
4. `:app:assembleDebug`

Keep the complete `build-output.txt` and `lint-results-debug.txt` if a gate fails.

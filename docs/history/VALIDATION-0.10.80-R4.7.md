# AUREA IPTV Player 0.10.80 R4.7 — validation report

## Scope

Complete source package based on R4.6. App version remains `0.10.80` / versionCode `171`. Changes are limited to OpenSubtitles file persistence/activation and permanent regression guards/documentation.

## Checks completed

- `tests/check-0.10.80-opensubtitles-attach-persist.py` — passed. Verifies single import, no second import/delete in VLC caller, persistent saved identity, VLC menu row and `:sub-file` attachment, playback position preservation, and the Media3 saved-file/overlay route.
- `tests/check-opensubtitles-settings.py` — passed.
- `tests/check-opensubtitles-canonical-url.py` — passed.
- `tests/check-0.10.61-opensubtitles-auth-restore.py` — passed.
- `tests/check-0.10.64-subtitles-local-formats-playback.py` — passed.
- `tests/check-subtitle-identity-safety.py` — passed.
- `tests/check-0.10.80-download-resume-hevc-subtitle.py` — 22/22 passed.
- `tests/check-0.10.80-ott-ui-vlc-controls.py` — 70/70 passed.
- `tests/check-0.10.80-phone-preflight-contract.py` — 49/49 passed.
- `tests/check-build-gate-completeness.py` — passed; 108 CI-local Python/shell references exist and 4 Windows release-identity gates match 0.10.80 / code 171.
- `tests/run-downloaded-subtitle-parser-tests.sh` — passed all listed format, encoding, timing, offset and malformed-input cases.
- `tests/run-subtitle-file-importer-smoke.sh` — passed direct import, bounded ZIP extraction, document URI import, app-private storage and unsupported-file rejection.
- Windows PowerShell stage-9 regex source patterns were checked against the current Kotlin blocks; the PowerShell script and build batch remain ASCII-only.
- Android XML and release identity checks were included in the regression suite.

## Inconclusive / not run

- `tests/run-native-core-tests.sh` exceeded the 240-second tool limit and was terminated; it is inconclusive, not passed.
- Windows PowerShell 5.1 execution was unavailable, so the real stage `[9/12]` PowerShell script was not executed here.
- No Android SDK Platform 36 or available Gradle 8.11.1 distribution was configured in this environment. Actual `:app:compileDebugKotlin`, Android unit tests through Gradle, `:app:lintDebug`, `:app:assembleDebug`, Windows 12-stage batch execution, APK install and on-device Samsung tests were not run.

## Required device verification

1. Open a VOD item in VLC-first playback, search OpenSubtitles, download a result and confirm captions appear without leaving the title.
2. Reopen the subtitle menu and confirm the `Downloaded · <language>` entry is present and selected.
3. Turn subtitles Off, select the downloaded item again, adjust timing, then delete and confirm the row disappears.
4. Close/reopen the same movie/episode and confirm the saved subtitle is offered and attached.
5. Exercise the Media3 route (e.g. force fallback) and verify the independent downloaded-caption overlay remains visible without video restart.
6. Run all 12 Windows build stages; install only after `BUILD SUCCESSFUL`.

## Theme limitation

The supplied HTML theme itself was not available in the attached conversation/library files, so exact HTML-to-native theme parity is not certified or changed in R4.7. See `THEME-COVERAGE-0.10.80-R4.7.md` for the source audit and required reference assets.

# AUREA IPTV Player 0.10.80 — R4.7 OpenSubtitles attachment correction

**App identity:** versionName `0.10.80`, versionCode `171`  
**Source revision:** R4.7  
**Base:** complete R4.6 source project

## Root cause fixed

The VLC-first OpenSubtitles path called `OpenSubtitlesClient.download()`, which already downloads, validates, imports and saves the subtitle in app-private `filesDir/subtitles`. The caller then passed the exact same bytes through the deterministic importer a second time. Both calls resolved to the same managed file. Its `finally` block deleted that file after `SubtitleMemory.save()` had recorded its path. `SubtitleMemory.get()` correctly discarded the now-missing entry, so the subtitle disappeared from the menu and could not be attached.

R4.7 now keeps the single managed file returned by `OpenSubtitlesClient.download()`, verifies that it exists and is non-empty, saves that exact `File` under the active source/title identity, and passes it to VLC activation. The second import and erroneous deletion are removed. The normal local-document-picker import remains unchanged.

## Playback paths

- **LibVLC:** the saved file path is placed in the current activity state, media is rebuilt with the existing `:sub-file=` option, and the playback position and speed are restored. The persisted file remains available to the downloaded-subtitle menu and on title reopen.
- **Media3:** retained its existing design: the single imported file is saved and parsed into timed cues, then drawn in `DownloadedSubtitleOverlay` without replacing the `MediaItem`, calling `prepare()`, or changing the video renderer/codec lifecycle.
- Both menus continue to expose the saved subtitle, Off, and delete controls.

## Regression coverage

Added `tests/check-0.10.80-opensubtitles-attach-persist.py` and connected it to CI. The mandatory Windows stage `[9/12]` PowerShell preflight now also verifies the VLC single-import/file-lifetime contract, saved-menu row, media `:sub-file` handoff, position preservation, and Media3 file/overlay path.

No changes were made to the download protocol, subtitle formats, OpenSubtitles authentication, API-key storage, VLC/Media3 routing or app version identity.

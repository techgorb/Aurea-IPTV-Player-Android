# AUREA 0.10.80 R4.7 source audit

## Source change

The VLC-first OpenSubtitles path previously imported the same subtitle twice through a deterministic storage path, then deleted the managed `File` returned from the first import. `SubtitleMemory` retained the deleted path; subsequent menu lookup correctly discarded the missing entry. R4.7 retains the exact `File` returned by `OpenSubtitlesClient.download()`, validates it, stores it against the current source/title, and uses it for VLC's `:sub-file` media option.

## Preserved

- R4.6 PlaybackRecoveryManager cache-key compile fix.
- R4.5 OpenSubtitles secure key editor, compact IME, encryption/read-back and player search UI.
- R4.2 unified native player chrome/action sheets, VLC-first routing, Media3 fallback, gestures, decoder preferences and OTT native styling.
- Existing download resume, HEVC selection, cross-engine handoff, subtitle formats/appearance, provider handling, database and Windows release gates.
- Existing app identity 0.10.80 / versionCode 171.

## Release gate

New CI regression test: `tests/check-0.10.80-opensubtitles-attach-persist.py`.
Windows stage `[9/12]` (`scripts/check-opensubtitles-settings.ps1`) now checks the VLC single-import/file-retention contract, menu row, media attachment, position handoff and Media3 overlay path.

See `VALIDATION-0.10.80-R4.7.md` for checks and tests not run. This source archive does not contain a verified APK.

## Theme status

The exact supplied HTML theme could not be located in the current conversation attachments or accessible Library files. The current app still has separate phone `MobileTheme` and older landscape `TVTheme` stacks. Exact theme parity is therefore not certified or claimed; see `THEME-COVERAGE-0.10.80-R4.7.md`.

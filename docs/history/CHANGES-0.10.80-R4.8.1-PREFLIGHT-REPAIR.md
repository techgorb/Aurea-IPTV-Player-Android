# AUREA 0.10.80 R4.8.1 — Windows stage [7/12] preflight repair

The app release identity remains `0.10.80` / versionCode `171`. R4.8.1 is a
source-package/preflight correction, not a new installed app version.

## Root causes from the user's actual Windows output

### 1. LibVLC action-sheet label drift

R4.8 changed the common player-options row from the older generic `Picture size`
label to `Aspect ratio · <mode>`, matching the Media3 row and the icon-based
aspect control requested for the player. The Windows preflight still searched
for `PlayerActionSheet.Item("Picture size` and rejected the valid LibVLC menu.

The gate now checks `PlayerActionSheet.Item("Aspect ratio` and verifies the
same semantic menu categories: Audio, Subtitles, Playback speed, Aspect ratio,
conditional Video quality, and Stream information. Subtitle settings and
subtitle timing remain additional LibVLC entries.

### 2. Unicode heart decoding in Windows PowerShell 5.1

R4.8 favourite cards use U+2665 (filled heart) and U+2661 (outline heart).
`Get-Content -Raw` in Windows PowerShell 5.1 uses the legacy system ANSI encoding
by default for UTF-8 files without a BOM. The source strings therefore did not
contain the Unicode characters that the checker expected, even though the
Kotlin files were valid UTF-8 and the Python regression passed.

All source/project text read by `check-phone-regressions.ps1` now uses
`[System.IO.File]::ReadAllText(..., [System.Text.Encoding]::UTF8)`. The script no
longer relies on default-encoding `Get-Content` for source inspection.

### 3. Safer block extraction

The stage-7 gate previously nested `IndexOf()` calls directly inside
`Substring()`. If a method marker moved or was absent, that could throw a raw
negative-index exception before the checker printed the relevant regression
message. A guarded `GetSourceBlock` helper now returns an empty block when a
boundary is missing, allowing the owning contract to report a clear failure.
The `onStop()` extraction is also guarded.

## Safety

No feature was deleted to make preflight pass. No blanket Lint suppression,
Lint baseline, `abortOnError=false`, skipped build stage, or weakened Gradle
release task was added. The original twelve-stage build remains mandatory.

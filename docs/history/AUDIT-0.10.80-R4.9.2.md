# AUREA IPTV Player 0.10.80 R4.9.2 — source audit

## Summary

R4.9.2 repairs the concrete Kotlin type/API errors reported by the user's Windows
`:app:compileDebugKotlin` log. It also strengthens the permanent release checks so
the same class of error is caught in Windows stage `[7/12]` and CI.

## Compile-error audit

- ExoPlayer seek increments are builder configuration and now occur before `build()`.
- Media3 `LibraryResult` is imported from the session package; `LibraryParams` remains
  imported from `MediaLibraryService`.
- `AutomotiveCommandPlayer` stores the delegate as a property for member access.
- Provider capability reference is imported in the shared auto-next resolver.
- Media metadata uses the Media3 `setAlbumTitle` builder method.
- Both mobile library adapters use their Activity as the dimensions' `Context`.
- Both responsive player layouts explicitly preserve `FrameLayout.LayoutParams`.
- Playback diagnostics accept `Throwable` and preserve PlaybackException-only details.
- Settings backup imports the exact background preference and media kind types.

## Release safety

- No Lint suppression, baseline, `abortOnError=false`, skipped Gradle task, or build
  stage bypass was added.
- The new source guard is additive to stage `[7/12]`; all original 12 build stages
  remain present.
- CI runs the same compile-contract test before Gradle compilation.
- Existing download resume, OpenSubtitles file persistence, HEVC, VLC-first routing,
  category background policy, media-library Android Auto integration, auto-next
  season ordering, cache identity and source-security work are retained.
- App identity remains `0.10.80` / code `171` for in-place update compatibility.

## Verification boundary

All 118 Python regression scripts, the new 12-point compile guard, stage-7 alignment,
226 Kotlin syntax parses, 34 Android XML parses, release audits and package checks
passed. Actual Android Gradle type compilation, lint, APK assembly and Windows
PowerShell execution were not possible in this authoring container and are not
claimed to have passed.

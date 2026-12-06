# AUREA 0.10.80 — R4.13.2 Kotlin compiler correction

## User-reported R4.13.1 compiler errors

The supplied Windows build reached `:app:compileDebugKotlin` and reported two diagnostics:

1. `AureaStyle.kt:81:22` — unresolved reference `AQUA`.
2. `UnifiedPlayerChrome.kt:89:57` — argument type mismatch: the high-bit colour literal was inferred as `Long`, while the helper accepts an `Int` stroke colour.

## Corrections

- `AureaStyle.kicker()` now uses `TvUi.accent`, an existing `Int` palette token. It matches `MobileUi.ACCENT` (`#83A9C4`) and removes the undefined `AQUA` symbol.
- The shared player button background now passes `0xFF28313A.toInt()` to the helper's `stroke: Int` argument.
- Added six exact regression assertions for both compiler failures, including palette alignment and rejection of the prior unconverted call.
- Wired the new Python and PowerShell guards into Windows stage [7/12] and the GitHub Actions source-regression job.

## Preserved constraints

- Native Android View/Kotlin app; no WebView, Compose migration, UI framework or Gradle dependency added.
- No changes to player behaviour, playback engine routing, subtitle/audio selection, TMDB matching, OpenSubtitles, downloads or background playback.
- Version name remains `0.10.80`; version code remains `175` because the R4.13 candidate has not produced a successful APK.
- Mandatory Kotlin compilation, unit tests, Android Lint and APK assembly gates remain enabled.

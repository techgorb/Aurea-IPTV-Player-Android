# AUREA IPTV Player 0.10.80 R4.10 — source audit

## Change type

Native UI system refresh to match the latest AUREA Atlantic Noir UI/UX reference.
The design source is retained in `docs/design/`. The 27-screen prototype is a
review artifact, not production Android code and not a native implementation
proof.

## Files and areas changed

- Shared phone tokens / primary actions: `MobileUi.kt`.
- TV palette and shared TV surfaces: `TvUi.kt`.
- TV poster/focus/backdrop treatments: `AureaStyle.kt` and the TV drawable
  selector resources.
- App/theme controls, dialogs, navigation/system bars: `styles.xml` and
  `colors.xml`.
- Mobile navigation, dropdown, choices, action sheet, Live selection, favourites
  and common player transport styling.
- Stage-7 PowerShell/Python regression guards and CI workflow.
- Legacy OTT UI regression expectation updated to reflect the new brand palette.

## Scope boundaries

- No provider parsing or credentials flow intentionally changed.
- No source database, migration, or data schema change.
- No playback engine routing, buffering, cache, handoff or MediaSession behaviour
  intentionally changed.
- No subtitle, OpenSubtitles, offline download, WorkManager or queue behaviour
  intentionally changed.
- No category background-play preference, Android Auto browse/transport or
  shared one-shot auto-next behaviour intentionally changed.
- No profiles or parental controls added.
- HTML prototype stays outside `app/src/main/assets` and is not loaded as a
  WebView. Native implementation continues to use Android UI surfaces.

## Regression safeguards

The R4.10 Atlantic Noir contract is invoked at Windows build stage `[7/12]` and
in CI. Existing R4.9.2 compile and R4.9.3 Lint blocker guards remain in stage 7
and CI. Android Lint remains mandatory. No baseline, broad lint suppression or
`abortOnError=false` change was introduced.

## Residual verification

A static source audit cannot prove actual layout rendering, touch target quality,
TV focus movement, player interaction or actual device compatibility. Actual
Android Gradle compilation, unit tests, Android Lint, APK assembly, installation
and runtime checks are still required on the Windows Android build machine.

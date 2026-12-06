# AUREA IPTV Player 0.10.80 R4.10 — Atlantic Noir UI refresh

## Scope

Apply the latest AUREA UI/UX review package (27 November 2026) to the native
Android application. The reviewed prototype and audit are retained under
`docs/design/`; the HTML prototype is not shipped as an app runtime asset.

## Design system

- Canvas: `#080D19`
- Primary surface: `#10192B`
- Secondary surface: `#15223A`
- Raised surface: `#1C2D49`
- Divider / border: `#2B3D5C`
- Primary text: `#F5F7FC`
- Secondary text: `#9EACC3`
- Ocean blue: `#168DB9`
- Aqua action / selection: `#59C9D1`
- Cool-aqua status: `#42D5CE`
- Success: `#69D9A8`
- Danger: `#EF4444`

Purple, pink/magenta and brown have been removed from shared native design
surfaces and selection/focus treatments.

## Native surfaces refreshed

- Shared mobile UI primitives and primary action styling.
- TV UI surfaces, dialogs, poster/focus treatments and remote selected states.
- Theme-level accent, window, dialog and launcher background resources.
- Phone bottom navigation, category/dropdown selected state, choice dialogs,
  player action sheet, player transport primary action and favourites.
- Native Live TV selected-channel treatment, preserving the portrait and
  landscape responsive layout.
- Existing TV focus selectors and source-tab selectors use the same aqua/navy
  system.

## Preserved behaviour

No provider protocol, source management, database schema, playback routing,
Media3/LibVLC lifecycle, subtitles, downloads, background playback, Android Auto,
auto-next, security or navigation business logic was intentionally changed by
the UI theme pass. Existing 27-screen design coverage is documented; it does not
claim all prototype interactions are native implementation evidence. No user
profiles or parental-control features were introduced.

## Preflight and CI

- Added `tests/check-0.10.80-r4.10-atlantic-noir-ui.py` and the equivalent
  Windows PowerShell stage-7 check.
- Added the Atlantic Noir regression check to Windows stage `[7/12]` and CI.
- Updated the legacy shared OTT UI regression expectation from the former violet
  accent to Atlantic Noir aqua; this was a test expectation update, not a
  suppression of a production check.
- Kept the R4.9.2 compiler guard, R4.9.3 Lint blocker guard, all 12 build stages,
  Android Lint enforcement, Gradle dependency pins and release identity.

## Release identity

`versionName 0.10.80`, `versionCode 171`. No database migration or dependency
upgrade is part of this UI-only revision.

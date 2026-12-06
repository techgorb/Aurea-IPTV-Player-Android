# R4.13.1 Source Audit

## Reviewed files

- `MobileUi.kt`
- `PlayerActionSheet.kt`
- `MobileSettingsActivity.kt`
- `scripts/check-phone-regressions.ps1`
- `tests/check-0.10.80-phone-preflight-contract.py`
- Legacy regression checks for Add Source, mini-player, TMDB bounded title matching, Live category selection, shared UI and app identity.

## Findings and disposition

- The player preflight colour mismatch was stale. R4.13.1 centralises the existing translucent dark sheet colour as `MobileUi.PANEL_OVERLAY` and keeps the same visual surface.
- The R4.8 Settings card-grid check was stale relative to the newer Minimal Dark prototype. It now checks the current native clean-list page and its six live category routes.
- Other encountered regression checks were updated only when current code had the equivalent or stronger behaviour. The TMDB two-pass bounded title search, provider-separated Live category multi-select, Add Source return path, and connecting mini-player state were verified in source.
- No blanket Lint suppression, Lint baseline, `abortOnError=false`, or disabled build gate was introduced.
- Build policy still requires Kotlin compilation, unit tests, official Lint, and APK assembly; failed Gradle gates remove any debug APK produced during `--continue`.

## Confidence boundary

The 125 Python regression scripts passed. This is static/source validation, not an Android compiler or runtime guarantee. Android Gradle compile, unit tests, official Lint, APK assembly, Windows PowerShell execution and physical-device tests remain unverified until the user runs the complete Windows build.

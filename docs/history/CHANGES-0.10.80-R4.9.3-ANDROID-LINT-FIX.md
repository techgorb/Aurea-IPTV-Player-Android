# AUREA IPTV Player 0.10.80 R4.9.3 — Android Lint blocker fix

R4.9.3 is a source revision of application version `0.10.80`, version code `171`.
It is based on the complete R4.9.2 source and preserves the established player,
background playback, Android Auto, cross-season auto-next, subtitle, download,
security and provider work.

## Findings from the supplied R4.9.2 Lint report

The report ended with **12 errors and 501 warnings**. The 12 errors were three
underlying categories:

1. **`MissingIntentFilterForMediaSearch`** — the existing
   `PlaybackKeepAliveService` media-library service did not register the
   `android.media.action.MEDIA_PLAY_FROM_SEARCH` action. The action is now added
   to that service's existing intent filter. The other MediaLibraryService and
   MediaBrowserService actions remain present.
2. **`WrongConstant` in `PlaybackKeepAliveService.kt`** — the invalid
   `LibraryResult.RESULT_ERROR_BAD_VALUE` value is replaced with
   `SessionError.ERROR_BAD_VALUE`, an accepted Media3 session error code.
3. **`UnsafeOptInUsageError`** — ten Lint diagnostics pointed to five references
   to the `@UnstableApi`-annotated service methods in `MobileNavigation` and
   `MobileSettingsActivity`. Both affected declarations now have an explicit,
   scoped `@androidx.annotation.OptIn(UnstableApi::class)` annotation.

The ten opt-in diagnostics were duplicated declaration/call-site messages; they
were not ten separate implementation defects.

## Regression prevention

- Added `tests/check-0.10.80-r4.9.3-lint-fixes.py` and the Windows PowerShell
  equivalent. They verify the manifest action, valid Media3 error constant,
  scoped opt-ins, continued Lint enforcement and invocation from Windows stage
  `[7/12]` and GitHub Actions.
- The new guard is additive to the existing 12-stage build. Kotlin compile,
  unit-test, Lint and APK assembly tasks remain mandatory release gates.
- Existing R4.9.2 compile-regression guards remain in place.

## Deliberately not changed

The 501 warnings are not treated as errors in this report. Many are
`SetTextI18n` localization warnings; the report also includes dependency-age,
`OldTargetApi`, orientation, icon, adapter-update and other advisory diagnostics.
They were not mass-suppressed or changed as part of this narrow correction.
No dependency was upgraded, no database migration was added, and
`targetSdk = 34` was left unchanged to avoid an unrelated compatibility change.

No `lint.xml` project-wide opt-in, `tools:ignore`, Lint baseline,
`abortOnError=false`, skipped task or build-stage bypass was introduced.

## Release identity

- `versionName`: `0.10.80`
- `versionCode`: `171`
- Media3: `1.5.1`
- LibVLC: `3.7.7`

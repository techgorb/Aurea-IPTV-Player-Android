# R4.13 source audit

## Package identity
- Application ID: `com.techgorb.iptvplayer.native`
- Version name: `0.10.80`
- Version code: `175`

## Base and changes
- Base: R4.12.1 native Android source.
- Design reference: supplied Minimal Dark HTML prototype, its orientation specification, QA record and contact sheet.
- First-run source onboarding was extended with native source-type selection and local M3U document selection.
- Phone and TV shared design tokens/components/dialogs/focus surfaces were unified to Minimal Dark.
- Prototype renderer routes are mapped to native screens; the source mapping is documented in `docs/design/AUREA_Minimal_Dark_Native_Implementation.md`.
- A new permanent R4.13 regression test runs in Windows stage [7/12] and CI.
- Existing R4.12 compiler fixes, known lint guards and product-feature regression scripts are retained.

## Lightweight profile
- No new Gradle dependency.
- No WebView or HTML asset in the app's runtime assets.
- No new UI framework, animated shader, runtime blur or continuously animated background.
- Existing native views, RecyclerView/catalogue paging, cached artwork and playback session are retained.

## Static risk review
- 27 HTML renderer keys are explicitly mapped; the design QA file separately reports 26 destinations rendered, a documented count discrepancy.
- App-owned popup/dialog foundations use shared phone/TV tokens, but there are individual dialog call sites whose complete composition needs screenshot/device review.
- Unsupported prototype Stalker hardware identifiers and M3U EPG URL remain omitted because the current native data model/provider flow does not support them.

## Known build and lint risks
- Four R4.12 compiler diagnostics are fixed in the carried R4.12.1 source.
- One additional missing `GradientDrawable` import in the new source onboarding screen was found during this audit and corrected in R4.13.
- The R4.9.2 reported `12 errors` Lint excerpt did not expose the individual error diagnostics. The R4.12 log did not reach Lint. Therefore the current complete Lint state remains unverified.
- Android Gradle compile, unit tests, official Lint and APK assembly require the user's Windows Android SDK/Gradle environment and have not run here.

## Required release evidence
A successful 12-stage Windows build, complete `lint-results-debug.txt` if present, installation/update, and phone/TV screenshot and interaction QA are required before declaring the UI fully complete or the APK releasable.

# AUREA 0.10.80 — R4.13 Minimal Dark native UI integration

## Design baseline

R4.13 uses the supplied `AUREA_Minimal_Dark_Orientation_Prototype.html`, its orientation specification and its contact sheet as the visual/interaction reference. The production app remains a native Android/Kotlin application. The HTML is kept under `docs/design/` only; it is not embedded in app assets and no WebView is introduced.

## Implemented in this source pass

### Add Source

- New first-run connection-type step for Stalker Portal/MAG, Xtream Codes, remote M3U and local M3U file.
- Continue opens the real native source-details form.
- Local playlists use Android's document picker and persistable read permission.
- Provider save/import continues through `CatalogRepository`, with real scan/discovery progress and the existing failure rollback path.
- Existing source editing, save-only and save-and-import actions remain available.
- Did not add demo-only Stalker device ID, serial, signature or device-profile fields: the existing native `Source` model/request flow does not currently persist or apply them. Did not add an M3U EPG URL field because the current source model/import pipeline does not persist/process it.

### Application-wide visual system

- Shared Minimal Dark phone tokens and native primitives in `MobileUi`.
- Matching TV palette and focus/selection surfaces in `TvUi`, `AureaStyle` and XML focus drawables.
- Shared native navigation, settings rows, dropdowns, choice dialogs, alert-dialog themes and player sheets use the same surfaces and accents.
- TV text-entry, progress, message and choices use the common TV surface helper.
- Static TV/home/detail backdrops were simplified to solid surfaces/overlays where practical.
- Existing player overlay gradients are retained only where needed for video-control legibility; they are static, not animated.

### Screen and route coverage

All 27 named renderer keys in the supplied prototype are mapped to native AUREA activities, settings pages or in-screen states in `docs/design/AUREA_Minimal_Dark_Native_Implementation.md`. The prototype's QA report says 26 destinations rendered; this discrepancy is documented rather than silently reconciled. Mapping is not equivalent to final device screenshot/interaction sign-off.

### AUREA functions retained

TMDB lookup and metadata matching; OpenSubtitles key/optional account/search/download; offline downloads with measured speed and ETA; compact audio/subtitle sheets; subtitle appearance/sync; floating mini-player; Live/VOD background playback; Android Auto MediaLibrarySession; provider-specific catalogue browsing; source/category visibility; diagnostics; backup and security workflows.

## Resource decisions

- No WebView, Compose migration, UI framework or Gradle dependency was added.
- Existing native views, RecyclerView adapters, image cache and player/session architecture are retained.
- Solid `GradientDrawable` surfaces and existing vector resources; no runtime blur, shader loops, continuously animated background, decorative bitmap/video or heavy shadow layers are added.
- Orientation/player handoff continues to use the existing playback ownership rather than intentionally creating a second player for the UI transition.

## Build corrections carried forward

The four reported R4.12 Kotlin diagnostics are covered by the R4.12.1 fixes and regression checks:
- `MobileLiveActivity.kt` category label is called as a function.
- Live and VOD scroll layout params use the correct `FrameLayout.LayoutParams` type.
- TV placeholder uses the scoped `TvUi.accent` palette.

During this additional source audit, the new source-type screen was also found to need the `android.graphics.drawable.GradientDrawable` import. It has now been added and is checked by the R4.13 source-flow contract.

Android `versionCode` is advanced from 174 to 175; `versionName` remains `0.10.80`.

## Not claimed

This is a first broad native integration pass, not a final visual QA certificate. Actual Android Gradle compile, unit tests, official Lint and APK packaging have not run in this environment. The old uploaded Lint excerpt reported a total of 12 errors but did not include their diagnostic IDs/files/lines; they cannot be safely diagnosed from the summary count. R4.12 itself stopped before Lint. The full Windows build must be used to get the current complete Lint result.

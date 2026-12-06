# AUREA IPTV Player 0.10.80 — change notes

## Download resume

- Added a pure resume planner for validator-backed and no-validator HTTP ranges.
- When a saved partial has no strong ETag/Last-Modified value, the downloader
  requests the last 64 KiB plus the remaining bytes.
- Requires a well-formed `Content-Range`, expected start offset, an end covering
  the append point, a valid total length and a matching body length when declared.
- Compares the returned overlap with the saved partial before appending.
- Persists a newly observed resource validator only after the overlap has passed.
- Keeps the protected HTTP 200 candidate-file/prefix-verification recovery when
  Range is ignored, rejected or the response cannot be safely validated.
- Adds a worker diagnostic event for verified overlap resumes.

## HEVC / playback buffering

- Decoder ordering now treats known `OMX.google.*` and `c2.android.*` decoders as
  software even if the device reports an inconsistent hardware-accelerated flag.
- Qualcomm/QTI, Exynos, MediaTek, Kirin/HiSilicon and Amlogic codec names are
  prioritized when Android's hardware flags are incomplete. The list is ordered,
  not filtered: software fallbacks remain available.
- Adds an HEVC codec inventory diagnostic with hardware/software flags and profile
  identifiers; it contains no media URL, credentials or request headers.
- Raises the Media3 VOD first-play threshold from 1,000 ms to 1,500 ms while
  retaining the existing maximum buffer and rebuffer reserve.
- Retains LibVLC forced hardware decoding. LibVLC network caching is now 1,200 ms
  for Live and 3,000 ms for VOD.

## Engine handoff state

- Media3-to-LibVLC handoff now includes selected embedded audio/subtitle track
  hints and subtitle-enabled state. A downloaded subtitle file is passed only
  when its overlay was active.
- LibVLC-to-Media3 handoff returns position, speed and available audio/subtitle
  selection state. Media3 applies matching track overrides after its track groups
  become ready, and abandons unresolved hints after bounded retries.
- The separate player Activities remain in place; the single common player UI is
  still a later, separately scoped priority.

## Subtitle appearance

- Added native Subtitle Appearance settings for font size (16/18/22/26 sp),
  background colour (black/charcoal/navy/warm dark), and background opacity (0–100%).
- Netflix-style defaults: 18 sp white text, subtle black drop shadow and 0%
  background opacity; the downloaded subtitle overlay is bottom-aligned.
- Shared preferences are applied to Media3 embedded captions, downloaded subtitle
  overlays and LibVLC Freetype subtitle rendering.
- Existing subtitle provider, import, offset and parsing functionality remains.

## Release safeguards

- Bumped application version to 0.10.80 (versionCode 171).
- Retained Gradle 8.11.1, AGP 8.10.1, Kotlin Gradle Plugin 2.2.21, compileSdk 36,
  targetSdk 34, minSdk 29, Media3 1.5.1 and LibVLC 3.7.7.
- Updated release-identity assertions and regression gates without rewriting the
  prior Windows PowerShell preflight implementation.


## Windows preflight correction (source package R1; app version unchanged)

- Replaced the stale stage [7/12] validator-only assertion (`Range: bytes=$previousBytes-` plus mandatory `If-Range`) with checks for the planned overlap start and conditional `If-Range` behavior.
- Corrected the subtitle UI assertion to match the actual user-facing “Background opacity” setting.
- Added the missing `$mobilePlayer` source read before checking Media3/LibVLC handoff restoration.
- Added `check-0.10.80-phone-preflight-contract.py` so these exact preflight/source mismatches are regression-tested.
- This is a packaging/preflight correction only: app `versionName` remains `0.10.80` and `versionCode` remains `171`.


## Kotlin compiler correction (source package R2; app version unchanged)

- The user's Windows Gradle output exposed a missing `android.widget.TextView` import in `MobileSettingsActivity.kt`, used by the subtitle font-size and background-colour controls.
- Added the missing import. The reported `setTextColor`, `background`, `contentDescription`, `text`, click-listener and lambda type-inference diagnostics were cascading from the unresolved `TextView` type.
- Added `tests/check-0.10.80-kotlin-imports.py` and a corresponding stage [7/12] PowerShell assertion to permanently guard the import and actual TextView usage.
- App release identity remains `0.10.80` / versionCode `171`; this R2 archive corrects the source/build gate, not the app feature set.


## Subtitle Media3 Lint correction (source package R3; app version unchanged)

- The R2 Android Lint report identified eight `UnsafeOptInUsageError` diagnostics, all within `SubtitleAppearanceSettings.applyTo` in `SubtitleAppearance.kt`.
- Added explicit `androidx.annotation.OptIn` and `androidx.media3.common.util.UnstableApi` imports, with a method-scoped `@OptIn(UnstableApi::class)`. This addresses the AndroidX marker correctly and avoids Kotlin built-in OptIn ambiguity.
- Added dedicated Python and Windows PowerShell regression tests and wired them into CI / the Windows stage [7/12] release preflight. The PowerShell test uses canonical path resolution and .NET file APIs to avoid the reported `Test-Path` illegal-path failure.
- No Lint suppression, baseline, or `abortOnError=false` workaround was introduced. App version remains 0.10.80 / versionCode 171.


## Player UX update (source package R4.8; app version unchanged)

- Added player-side subtitle sync/font size/text colour controls for both player paths, with the Media3 embedded-track delay limitation accurately exposed.
- Replaced large favourite stars with small heart badges and shared long-press Add/Remove actions across Home, VOD, Live and poster views.
- Added a portrait 16:9 VOD preview layout, responsive landscape fullscreen, a separate rotation lock and bottom-corner fullscreen toggle on Media3 and LibVLC.
- Replaced the `AR` label with an aspect-ratio icon and stopped changing ratio merely by opening its selector.
- Refined the phone Settings landing page with a six-category grid/section heading.
- Preserved R4.7 OpenSubtitles file persistence/attachment, R4.6 cache-key recovery and all earlier build/Lint safeguards. See `CHANGES-0.10.80-R4.8-PLAYER-UX-UPDATE.md`.


## R4.9 — category background playback, Android Auto and cross-season auto-next


Source revision only. Android app identity remains `versionName 0.10.80`, `versionCode 171`.

## Category-specific background playback

- Retained the original Live, Movies and Series background switches as defaults.
- Added explicit per-source, per-content-kind and per-provider-category overrides. An explicit override takes precedence over the kind default; clearing the override returns to inherited behaviour.
- Routed primary playback, Activity stop/visibility handling, decoder recovery, service start/refresh and service teardown through the same exact category policy.
- Turning off a category does not stop an unrelated category. Changing a preference while the current player is still visible does not tear down its foreground playback.
- A final service-entry guard independently checks the active source and category before a foreground playback service can start.
- Settings > Playback groups provider-category overrides by source and content kind, shows inherited/overridden state, and offers reset-to-default.
- Added defaults and overrides to preference backup/restore; old version-1 backups without these optional fields remain importable.

## Android Auto and external transport controls

- Replaced the legacy background-service session owner with Media3 `MediaLibraryService` / `MediaLibrarySession`, while retaining owner-safe player lifetime, decoder recovery, notification and foreground-service handling.
- Exposed a library tree of enabled Live TV sources, their enabled provider categories and playable channel items. VOD categories are not exposed in the Android Auto browse tree.
- Selecting a car-browsed channel resolves the existing provider URL through the source-specific Xtream, Stalker or M3U/companion path; media metadata contains human-readable title/source/category data, not credentials or raw provider URLs.
- Live next/previous transport commands resolve the adjacent indexed channel in the same category and verify that category still permits background playback.
- Live media items do not advertise time seeking. Seek-forward and seek-back are only enabled for finite seekable VOD items. The player seek increments are 10,000 ms.
- Preserved the superclass `MediaSessionService.onStartCommand()` call. AndroidX documents it as `@CallSuper`; its default implementation handles media-button intents and null-intent crash recovery. (https://developer.android.com/reference/androidx/media3/session/MediaSessionService)
- Registered the media-library service in the manifest with mediaPlayback foreground-service type, the platform MediaBrowserService compatibility action, and Android Auto's media-app descriptor.
- Android Auto is treated as an audio media surface. This integration does not provide in-car video playback. Android's current car documentation separates media and video app categories and routes media browsing through `MediaLibraryService` / `MediaSession`. (https://developer.android.com/media/implement/surfaces/cars)

## Auto-next episode, including next season

- Added a single shared `AutoNextEpisodeResolver` and one-shot `AutoNextEpisodeGuard` used by the VLC-first phone player, foreground Media3 phone player and background Media3 service.
- Added a phone Playback setting. It defaults Off, preserving the existing no-surprise playback behaviour.
- Xtream resolves provider season/episode metadata using the full series episode catalogue. Stalker loads season directories and paged episode data in order. An M3U source can use a supported Xtream companion API when it supplies a complete matching series list.
- Before treating provider data as complete, the resolver checks that it contains the currently playing item and valid season/episode numbers. Numeric provider season IDs and arbitrary stream IDs are never treated as episode ordinals.
- Stalker must fully load each season in order before crossing to the next. Failed or partial earlier seasons block a cross-season jump.
- Plain M3U has no general all-season catalogue endpoint. Without a complete companion catalogue, it advances only to the immediately consecutive numbered episode already cached in the same season. It does not invent URLs or skip missing numbers.
- When no valid next episode is available, or the next episode's category forbids background playback, the retained background session is released rather than continuing unexpectedly.
- Existing TV-player preferences and older backups are retained.

## Build and validation safeguards

- Preserved the 12-stage `BUILD-IPTV-PLAYER-WINDOWS.bat` release process and historical Windows/source regressions.
- Updated obsolete regression expectations to assert the current category-aware policy, MediaLibraryService owner and shared cross-season resolver. Kept these tests active rather than deleting them.
- No Lint baseline, blanket suppression, `abortOnError=false`, skipped Gradle gate or dependency version drift was introduced.
- All Media3 dependencies remain pinned to 1.5.1; LibVLC remains 3.7.7.


## R4.9.1 — Windows stage-[7/12] preflight alignment repair

- Replaced three obsolete PowerShell assertions with exact checks for the R4.9 Media3 `MediaLibrarySession` and `Notification.MediaStyle` implementation, service-side UI-visibility reader, and current season-first auto-next resolver.
- Added a permanent PowerShell/source alignment regression to CI.
- No Android playback feature code, dependency version, or application release identity changed.
- See `VALIDATION-0.10.80-R4.9.1.md`; actual Windows/Android Gradle build remains to be run on the development machine.

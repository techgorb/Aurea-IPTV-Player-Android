# AUREA Minimal Dark — Native Android Implementation Guide

## Design source and implementation rule

The approved source of truth for this iteration is `AUREA_Minimal_Dark_Orientation_Prototype.html`, together with `AUREA_Minimal_Dark_Orientation_Spec.md`, its Chromium QA record and the screen contact sheet. The HTML is a visual/interaction reference only. The production application remains native Android/Kotlin; the prototype is not copied into app assets, WebView, or an embedded browser.

## Native design tokens

| Token | Value | Purpose |
|---|---|---|
| Background | `#0B0D10` | Main screen canvas |
| Surface | `#11151A` | Cards, sheets and dialogs |
| Surface 2 | `#171D23` | Inputs and secondary surfaces |
| Surface 3 | `#202830` | Raised controls and inactive buttons |
| Text | `#F1F2F3` | Primary text |
| Muted | `#A0A8B0` | Supporting text |
| Subtle | `#707B85` | Secondary metadata |
| Accent | `#83A9C4` | Selected/interactive state |
| Strong accent | `#A6C5DA` | Focus and icon emphasis |
| Soft accent | `#253747` | Selected row/focus fill |
| Divider | `#28313A` | Hairline borders |
| Primary action | `#DBE5EB` | Main button with `#10161B` ink |

Keep this palette in the shared `MobileUi`, `TvUi`, `AureaStyle`, theme resources and shared controls. Avoid per-screen palettes, animated backgrounds, runtime blur, shader loops, heavy drop shadows and decorative bitmap backgrounds. Use solid surfaces, 1dp borders, native vectors, existing image cache and existing RecyclerView/Media3 components.

## Native screen mapping

The prototype HTML defines 27 named `screenRenderers` destinations. Its accompanying Chromium QA report says 26 screen-map destinations rendered; this count difference is retained as a documentation discrepancy rather than silently reconciled. The mapping below accounts for every named renderer. This is a source mapping, not a claim that every native surface has passed visual/device QA.

| Prototype renderer | Native implementation |
|---|---|
| `welcome` | `MobileHomeActivity` first-run/empty state |
| `sourceType` | `MobileSourceActivity.buildSourceTypeScreen()` |
| `addSource` | `MobileSourceActivity` provider details form |
| `sourceTest` | Actual `CatalogRepository.scan()` / Stalker discovery and status reporting |
| `setupDone` | Actual imported catalogue summary followed by native Home; no demo success state |
| `home` | `MobileHomeActivity` |
| `live` | `MobileLiveActivity` |
| `movies` | `MobileLibraryActivity` / `MobileAllLibraryActivity` |
| `series` | `MobileSeriesActivity` |
| `detail` | `MobileVodDetailsActivity` |
| `seriesDetail` | `MobileSeriesActivity` season/episode selection and native episode playback; TV equivalent `SeriesEpisodesActivity` |
| `search` | Native home/library search with `SearchResultsAdapter` |
| `downloads` | `DownloadsActivity` |
| `sources` | `MobileSourceManagerActivity` |
| `sourceEdit` | `MobileSourceActivity` with an existing `sourceId` |
| `settings` | `MobileSettingsActivity`; TV equivalent `SettingsActivity` |
| `playback` | Playback category page in `MobileSettingsActivity` and TV Playback settings |
| `playerSettings` | Shared `UnifiedPlayerChrome` / `PlayerActionSheet` plus Playback settings |
| `subtitles` | Player subtitle sheet, OpenSubtitles settings and `SubtitleAppearance` |
| `appearance` | Native subtitle appearance controls in `SubtitleAppearance` and player settings |
| `epg` | Inline Live EPG rail and `EpgGuideActivity` |
| `storage` | `MobileUsageActivity`, `MobileBackupActivity` and Downloads storage controls |
| `connected` | Native external-media handoff and retained playback session |
| `androidAuto` | `PlaybackKeepAliveService` MediaLibrarySession browse/transport callbacks |
| `privacy` | `MobileSecurityActivity`, `HiddenContentActivity` and local privacy controls |
| `about` | Existing About/settings entry points on phone and TV |
| `player` | `MobilePlayerActivity`, `PlayerActivity`, `VlcFallbackActivity` and shared player chrome |

The native app intentionally retains functions absent from the UX demo: TMDB API/key and artwork matching; OpenSubtitles API key, optional account, search and download; local/offline download queue with speed and ETA; floating mini-player; background playback; Android Auto/media session; provider-specific cataloguing; source/category visibility; diagnostics; backups and security controls. These are not removed to imitate the smaller prototype.

## Menus, submenus and dialog surface policy

Phone surfaces use `MobileUi` tokens for cards, buttons, inputs, labels, the shared `MobileDropdown`, `MobileChoiceDialog`, `PlayerActionSheet`, navigation and the app alert-dialog themes. TV surfaces use the corresponding `TvUi`, `AureaStyle` and TV focus drawables. The same shared phone player controls and compact right-side sheet are used by both playback paths. Platform-owned permission/document pickers remain Android-owned, while app-owned settings, provider, source, player, audio/subtitle and confirmation surfaces use the AUREA surfaces.

The code inventory contains many individually constructed AlertDialogs and PopupWindows; shared theme/resource consistency does not by itself prove each dialog's exact visual composition or interaction. Each unique confirmation/error/empty/progress/selection state remains part of the native screenshot and device QA checklist below.

## Add-source flow

First-time source setup now begins with a native connection-type chooser for Stalker Portal/MAG, Xtream Codes, remote M3U and local M3U file. Choosing local file uses Android's document picker and persistent URI permission. The detail form then uses the current native `Source` model and the actual provider repository/import pipeline.

The prototype shows optional Stalker device ID, serial number, signature and device-profile values. Those are *not* added here: the current native `Source` data model and request pipeline do not persist or apply those fields. The app must not display fake fields that it cannot use. The prototype's M3U EPG URL is similarly not added to the current source form unless the native model and XMLTV import pipeline are extended in a separate verified feature change.

## Player and orientation behaviour

- VOD portrait: top 16:9 video surface; scrollable title/metadata/synopsis/actions below.
- VOD landscape: immersive playback; rotation lock pins the current orientation; unlocking allows sensor rotation without resetting playback state.
- Live portrait: top preview; provider/category filter and channel list below; the selected row expands to a horizontally scrolling programme rail.
- Live landscape: immersive video and translucent left channel drawer; channel selection switches the current stream and closes the drawer.
- Audio/subtitle selectors remain compact side sheets; they do not take over the whole player.
- The same player/session must be reattached across layout/orientation changes rather than recreated to preserve timeline, channel and selected tracks.

## Lightweight implementation constraints

- Keep the UI native Kotlin/View-based; do not embed this HTML or introduce a WebView.
- Do not migrate the application to another UI framework merely to copy the prototype.
- Keep the existing RecyclerView adapters and image cache; do not eagerly materialise large provider catalogues into screen views.
- Use solid `GradientDrawable` surfaces and 1dp strokes; no runtime blur, animated shader loops, continuous background animation or decorative video/bitmap layers.
- Use the existing Media3/LibVLC playback architecture and shared player session; do not start a second player for visual transitions or the mini-player.
- R4.13 adds no Gradle dependency. The only package identity change is versionCode 175.

## Scope and verification limits

The prototype's Chromium checks validate only its own simulated screens. Provider login, actual streaming, guide responses, offline downloads, Media3, Android Auto, native lifecycle behaviour and permissions require the real app and device. Native source checks are regression contracts, not proof of runtime rendering. Final sign-off requires the Windows 12-stage build, Android unit tests, official Lint, APK assembly, and screenshots/interactions on a phone and Android TV device.

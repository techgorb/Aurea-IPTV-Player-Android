# AUREA IPTV Player 0.10.80 — R4.9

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

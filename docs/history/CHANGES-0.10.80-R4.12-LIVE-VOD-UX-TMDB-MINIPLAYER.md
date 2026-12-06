# AUREA IPTV Player 0.10.80 — R4.12

## Live TV interaction update

- Live navigation now opens the complete globally enabled source collection; it no longer asks the user to select one source first.
- The Live category menu contains All and independent provider visibility checkboxes, followed by source-grouped category lists. Multiple providers can be visible concurrently.
- The new Live visibility preference is separate from global source enablement and separate from background-play permission. Hiding a provider in the Live picker does not disable it in Manage Sources.
- Channel search sits above the category picker and filters the currently visible source/category selection.
- Selecting a channel starts the inline player above the list. The selected channel row expands with a horizontally scrollable, time-aligned programme guide.
- Landscape Live becomes a full-screen video surface with a translucent, toggleable left channel drawer. Search and the source/category selector remain at the top of the drawer.
- The full-player action transfers the existing selected channel/player to the full-screen player Activity rather than resolving and starting a duplicate stream.

## VOD layout and rotation

- Portrait playback uses a 16:9 video at the top and scrollable title, description and information below it, following the supplied Atlantic Noir prototype's YouTube-like hierarchy.
- Landscape playback is full screen. The player exposes rotation lock; when unlocked, returning the handset to portrait restores the compact video + information layout.
- The supplied Atlantic Noir prototype remains design documentation. Native Android screens remain the shipped UI.

## Feature preservation and repairs

- Preserved the existing floating mini-player and single shared playback runtime for both Live and VOD. The mini-player now shows a connecting state while a Live provider URL resolves; transport controls become active when a media item exists.
- Live requests its foreground media service before the provider URL lookup suspends, and its URL resolver is not cancelled when an eligible background session is covered by another Activity. A service start result is propagated to callers instead of being assumed successful.
- VOD portrait player info now includes TMDB title, year, rating/vote count, overview, genres, cast and director when a confident match is found. Results are discarded if they belong to a title that is no longer active.
- TMDB title candidates now include likely multi-word windows across the entire decorated provider title. The client can search further candidates when the initial set does not produce a strong match; final confidence checks remain in place.
- OpenSubtitles API key/account settings, encrypted credential handling, search and subtitle download remain available in the compact player sheet.
- Audio and subtitle selectors/settings remain in the existing compact action sheet, styled with Atlantic Noir; no full-screen replacement panels were introduced.
- VOD offline download, cache-backed offline playback, WorkManager progress, download speed and remaining-time display remain connected.

## Release identity

- `versionName`: `0.10.80`
- `versionCode`: `173`

## Background playback behaviour

Background playback is still off by default. Users can enable the Live TV, Movies and Series defaults independently, and can add provider/category overrides. The Live picker visibility checkbox is intentionally not a background-play permission and does not mutate the global source enabled state.

`PlaybackKeepAliveService.start()` now returns whether the exact active snapshot was eligible and the foreground-service start request was accepted. This is not proof that Android completed foreground promotion or that playback survived device-specific battery restrictions; the physical device test remains required.

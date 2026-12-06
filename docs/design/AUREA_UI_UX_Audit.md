# AUREA IPTV — Atlantic Noir UI/UX audit

**Review build:** `aurea_iptv_ui_reviewed.html`  
**Audit date:** 27 November 2026  
**Scope:** onboarding, source management, browsing, playback, downloads, settings, connected playback and dialog states.

## Design direction

The revised palette is **Atlantic Noir**: deep graphite/navy surfaces, ocean-blue actions and cool-aqua status accents. The visible theme preview uses the same three colours. Purple, pink/magenta and brown are excluded from the design-system surfaces. Typography, dividers, selected states and icon controls use the same cool-toned system.

## Full screen inventory

The prototype contains and renders all **27 top-level screens**:

1. Welcome
2. Source type selection
3. Source details
4. Connection test
5. First sync
6. Setup complete
7. Home
8. Live TV
9. Movies
10. Series
11. Series detail / episodes
12. Downloads
13. Settings
14. Manage sources
15. Playback settings
16. Connected playback
17. Download settings
18. EPG settings
19. Appearance
20. Storage
21. Privacy
22. Smart features
23. Diagnostics
24. About
25. Player
26. Player controls
27. Dialog gallery

## Detailed review and interaction coverage

### Source setup and management

- Source methods: M3U, Xtream Codes, Stalker Portal / MAG, and local playlist file.
- Source-specific forms, required-field checks and password reveal behavior.
- Stalker Portal URL, registered MAC and device profile.
- Connection-test, initial sync and setup completion path.
- Per-source manage, refresh, edit/remove affordances and refresh interval persistence.
- Confirmations and contextual refresh feedback.

### Live TV and VOD

- Long category lists are handled by searchable dropdowns rather than horizontal genre chips.
- Favorites and Recently Played are at the top; source checkboxes filter the category's content per provider.
- Live TV is responsive: portrait preview above the channel list; landscape preview left with channel list on the right.
- Tapping a channel expands Now/Next EPG information inline without leaving the screen.
- Movies and Series use the same category model.
- Series detail uses compact season tabs and updates the episode collection when seasons change.

### Player and downloads

- The player has visible audio/subtitle entry points and a contextual player-settings panel.
- Aspect ratio uses a compact icon. Taps cycle Fit → Fill → 16:9 → 4:3 → Stretch with a transient floating label; there is no large ratio menu.
- Download progress is represented on the title, on the Downloads screen and in the compact global download tray.
- Pause/resume state is shared across those UI surfaces in the prototype.

### Settings and dialogs

- Playback, connected playback, downloads, EPG, appearance, storage, privacy, smart features, diagnostics and about pages.
- The 13-entry dialog gallery covers source error, refresh, remove source, cancel, quality, audio, subtitles, sleep timer, clear cache, EPG refresh, permission, network error and playback error.
- Additional settings modals tested include EPG refresh/interval/timezone/offset/clear guide, download quality, cache clearing, privacy info, diagnostics tests/logs and report copying.

## Phone-feature regression requirements surfaced by the user's Android preflight

The prototype includes interaction previews/specification for the following requirements. These previews are **not evidence that the native Android regression checks pass**.

1. **Background media controls:** show media-session Play/Pause/Stop state and a media-style notification concept.
2. **Android Auto browsing/playback:** browse enabled sources and categories only; play only enabled channels; provide live next/previous; expose seek controls for seekable VOD only.
3. **Auto-next:** optional and off by default; one-shot; one shared pending action across phone, VLC and background playback owners; resolve episodes season-first across provider seasons; preserve backward-compatible settings backup/restore behavior.

## Prototype QA result

- Screens rendered: **27 / 27**.
- Interaction/assertion checks: **108 passed, 0 failed**.
- Browser runtime exceptions: **0**.
- Dialog gallery entries tested: **13**.
- JavaScript syntax check: passed in the local validation pass.

The QA assertions cover the simulated browser UI, not native application behavior. A passing prototype check must not be presented as a passed Kotlin, Android Lint, Gradle or APK test.

## Native Android implementation still required

- Connect background playback to a Media3 `MediaSession` and foreground media playback service; publish proper media-style notifications and actions.
- Implement Android Auto / Android Automotive browse and playback through the appropriate Media3 `MediaLibraryService` integration, filtering browse nodes and playback eligibility by enabled source/category/channel configuration.
- Implement live previous/next and conditional VOD seek support in the session/controller layer.
- Create a single persisted auto-next coordinator shared by phone UI, VLC-style playback surface and background playback owner. Enforce one-shot consumption, season-first ordering across provider seasons and one canonical pending action.
- Add backward-compatible preference backup/restore or migration for the new auto-next settings model.
- Connect source refresh scheduling to Android WorkManager with per-source intervals and network constraints.
- Bind the download UI to the actual shared download repository/work manager and real pause/resume/cancel operations.
- Wire actual Stalker authentication, playlist/EPG parsing, video surface aspect scaling and subtitle/audio selection into the Android app.

## Performance implementation guidance

- Use native Android views/Compose and Media3; do not ship the HTML prototype in the player app.
- Load artwork only when visible; keep poster thumbnails small and use a bounded memory/disk image cache.
- Avoid heavy blur, continuous background animation and autoplay previews.
- Keep the video surface and playback pipeline isolated from browsing recomposition/state churn.
- Use one source of truth for downloads, source enablement and auto-next state.
- Preserve TV/remote focus order, Android Back behavior, content descriptions and accessible hit targets.

## Deliverables in this package

- `aurea_iptv_ui_reviewed.html` — standalone interactive prototype.
- `AUREA_Atlantic_Noir_27_Screen_Contact_Sheet.jpg` — overview of all 27 screens.
- `AUREA_Responsive_State_Previews.jpg` — portrait/landscape Live TV and additional state previews.
- `reviewed_qa_results.json` — machine-readable UI test results.
- `screen-previews/` — individual screen captures.

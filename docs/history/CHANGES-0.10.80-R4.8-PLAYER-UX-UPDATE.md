# AUREA IPTV Player 0.10.80 — R4.8 player UX update

**App identity:** versionName `0.10.80`, versionCode `171`  
**Source revision:** R4.8  
**Base:** complete R4.7 project, including its OpenSubtitles attachment fix

## 1. Subtitle controls

- Both player paths expose a player-side `Subtitle settings` page with timing, font size and text colour choices.
- Text colour is persisted with the existing font size/background colour/background opacity preferences.
- The Media3 embedded `SubtitleView` and downloaded-caption overlay apply the saved font and colour immediately.
- LibVLC applies the selected font and text colour through the Freetype media options. As the native LibVLC rendering options are set on the media instance, the current VLC media displays the saved change after media reload; the UI reports that rather than claiming a live update.
- Timing uses LibVLC's subtitle delay for embedded and saved captions. Media3 does not expose a built-in offset for embedded text tracks through the project's current public control path; timing controls therefore work for imported/downloaded captions and the limitation is stated in the UI.

## 2. Favourites

- Replaced favourite star controls with small outlined/filled hearts on Home rails, per-source and all-source VOD posters, VOD details, Live TV and TV poster cards/rails.
- Heart controls sit at the top-right of the poster where artwork exists.
- Tapping the heart toggles favourite state. Long-pressing the heart or its title card opens the shared Add/Remove from favourites action, including in the favourites view.
- The action dialog updates the calling screen through its existing refresh callback.
- Rating stars remain rating indicators; they are not favourite buttons.

## 3. Responsive VOD player

- Both `MobilePlayerActivity` (Media3) and `VlcFallbackActivity` (LibVLC) now support the portrait compact layout: a 16:9 video window at the top and title/details below.
- VOD playback follows the device sensor. Landscape expands to immersive fullscreen; returning to portrait restores the compact layout.
- A dedicated top-row rotation-lock control locks the current orientation and unlocks back to sensor rotation.
- A bottom-row fullscreen control toggles fullscreen/windowed presentation independently of the system rotation lock. In portrait it can manually expand the video; in landscape it can return to the compact windowed presentation.
- The compact portrait control row hides audio and speed shortcuts to fit the screen; those actions remain available from More.
- Live playback retains its landscape-first behaviour.

## 4. Aspect ratio control

- Replaced the visible `AR` text with a picture-frame icon in the shared player chrome.
- Both players open the same selectable modes: Auto, 16:9, 4:3 and 21:9.
- The ratio is applied only when a menu option is selected. Merely opening the control no longer cycles the ratio.

## 5. Settings navigation

- The native phone Settings home uses a clearer heading and a six-area card grid: Connections, Downloads & storage, Library & artwork, Subtitles, Playback, and Security & privacy.
- Existing settings pages and their actions remain wired; this is a native Android layout, not a WebView.

## Preserved behaviour

- R4.7 OpenSubtitles: one validated app-private file is retained, indexed, visible in the subtitle menu and attached to LibVLC; Media3 continues to use the separate timed-caption overlay without replacing the current MediaItem.
- R4.6 PlaybackRecoveryManager cache-key propagation and foreground/background owner retention.
- Previous download overlap-resume logic, HEVC decoder ordering, VLC-first/Media3 fallback, track/position/speed handoff, API 36/LibVLC compatibility, explicit AndroidX Media3 `UnstableApi` opt-in, TextView compiler import and UTF-8/BOM Lint correction.
- 12-stage Windows release gate; no Lint baseline/suppression or disabled Lint failure gate was added.

## Runtime considerations

- Portrait compact VOD layout and orientation/fullscreen behaviour need on-device confirmation on the target phone and different Android navigation modes.
- Media3 embedded subtitle delay remains unsupported by the current public player control path; imported/downloaded captions can be offset.
- LibVLC subtitle font/colour media options are applied on media reload, while Media3 changes are applied to the current caption renderer/overlay.
- The exact previously mentioned HTML/CSS sample theme was not present in the available Library attachments during this source pass. R4.8 refines the native Settings surface but does not claim pixel-identical HTML theme reproduction.

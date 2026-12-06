# AUREA 0.10.80 R4.7 — theme coverage audit and reference blocker

## Reference asset availability

No HTML/HTM/CSS theme file was present in the current conversation uploads or the available Library files during this pass. The available image is an older 1268×709 playback screenshot showing the old subtitle-track popup; it is not the HTML theme and does not specify the Home, Live, Movies, Series, Details, Downloads, Settings or source-management designs. The available pasted text is playback diagnostics, not HTML/CSS.

An exact theme port therefore cannot be verified or safely reconstructed from the available material. R4.7 leaves existing theme/layout resources intact rather than substituting an invented design.

## Current theme split identified in source

- The phone app uses the application-level `MobileTheme`, with the shared `MobileUi` midnight/indigo/cyan palette and native dialogs/popups.
- Media3 and LibVLC share `UnifiedPlayerChrome` and `PlayerActionSheet` for the phone player.
- A separate legacy landscape/TV activity stack still explicitly uses `TVTheme` and the distinct `TvUi` / `AureaStyle` system with a gold accent. Activities include `HomeActivity`, `VodDetailsActivity`, `EpgGuideActivity`, `SeriesEpisodesActivity`, `PlayerActivity`, `SourceManagerActivity`, `SettingsActivity`, `SourceActivity` and `BrowserActivity`.

If the requested sample theme is intended to cover both the phone and landscape/TV activity stacks, this split is a concrete coverage gap. If it is phone-only, the target should be limited to the phone-native screens and shared player.

## Required source material for the exact port

Provide the original `.html` file and any linked CSS, fonts, logos, icons, images or other local assets. The visual design can then be translated into native Android layouts/drawables while keeping playback, menus, navigation and other interactions native; this project does not need a WebView.

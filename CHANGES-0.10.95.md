# AUREA IPTV Player 0.10.95
Includes everything in 0.10.91–0.10.94.

## Blank strip at the top, now fixed in the players too
- The movie/episode player (Media3), the VLC player and Live TV now always draw edge to edge.
- In portrait they pad themselves from the current status-bar size, so leaving full screen can't leave a gap.

## On/off switches show their state
- Every switch is now green with a white knob when on, and dark with a grey knob when off.
- Security's "Biometric unlock" and "Hide in recent apps" are proper switches now, instead of "· On/Off" buttons.

## Categories and loading, TiviMate style (checked against your captures)
- **Xtream:** TiviMate makes the same 6 bulk requests this app makes (categories plus full lists for Live, Movies and Series, in parallel). The differences are fixed:
  - On a first import, categories are listed as soon as they arrive, before any titles.
  - Opening a category whose titles aren't loaded yet fetches only that category (`get_vod_streams&category_id=`) and shows it.
- **Stalker:** TiviMate fetches only category lists, then pages when you open a category. The app now does the same:
  - Adding or refreshing a source fetches the Movies and Series categories and stops. It no longer samples every category or bulk-indexes every title in the background, and any leftover background index job from older versions is cancelled.
  - When the portal has a separate Series module, the type=vod categories are listed as Movies straight away.
  - Opening a category shows the first 2 pages straight away; more load as you scroll.
- **"All" is at the top** of the Movies and Series category menus, as it already was in Live TV. "Clear Recently Played" moved to the bottom.
- **Provider-side search:** still on. Stalker searches the portal and Xtream searches the provider's list, and the results are merged with what's already loaded.

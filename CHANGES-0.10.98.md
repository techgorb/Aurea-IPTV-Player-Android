# AUREA IPTV Player 0.10.98
Includes 0.10.97's fix for adding sources.

## Stalker Live TV not showing
- **Cause:** the Live TV source filter saved a list of the sources that were switched on, so any source added later started out hidden. A deleted and re-added Stalker portal got a new number and so was hidden. The channels had loaded (5,120 in your log); they just weren't listed.
- **Fix:** the filter now saves only the sources you switched off, so new sources show by default. The old list is reset once.

## Stalker counts
- Setup and refresh now read the portal's own totals for Movies and Series again, one request per section, without downloading every title. Older versions did this as part of the full download, which is why the counts were correct before.
- The source list shows, for example, "Stalker · 5,120 live · 41,800 movies · 3,100 series". The add-source and refresh messages show the same summary.

## Casting
- **Why it didn't work:** with Google's standard Cast receiver, only public M3U links without headers or logins were allowed. Every Stalker, Xtream and credentialed M3U item was refused before anything was sent to the TV, and nothing was logged.
- **New phone relay:** the TV plays from the phone over Wi-Fi, and the phone fetches from the provider with the right headers.
  - Your login and password never go to the TV.
  - HLS playlists are rewritten so every piece goes through the phone, with the access headers the Cast receiver needs.
  - Xtream live `.ts` streams are switched to the panel's `.m3u8` version, because Chromecast can't play raw TS.
- **Requirement:** the phone and TV must be on the same Wi-Fi. A VPN on the phone may block local connections.
- **Logging:** every Cast step (session start/end, load request and mode, TV player error, timeout, failure reason) now goes to Settings › App log under CAST.
- **Format limits:** MKV/AVI movies may not play on older Chromecasts; that's a limit of the TV device, and the log will show it.

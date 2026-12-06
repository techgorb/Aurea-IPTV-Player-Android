# AUREA IPTV Player 0.12.6

Install it over 0.12.5. There's no need to clear data.

## Stalker: "More like this", actor pages and smart search now search the portal
- **Cause:** portal searches were held back whenever a playback session was kept for the mini-player, even a paused one (background play is on by default), and whenever the phone was on mobile data. So on Stalker these screens only ever checked the few titles already saved on the phone.
- Screens you open yourself ("More like this", an actor's page, smart search) now always search the portal for the titles they need. That's a handful of searches, done one at a time.
- Home rows and recommendations (built in the background) still wait for Wi-Fi, but now only pause while something is **actually playing**. If they had to wait, they try again in 30 minutes instead of 12 hours.
- **New App log line:** `TMDB LIBRARY_MATCH` shows how many titles were found on the phone, how many portal searches ran, how many found something, and why searches were skipped. No titles are logged.

## App log
- Download entries no longer show titles when "Titles in log" is off.

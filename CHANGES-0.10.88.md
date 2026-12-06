# AUREA IPTV Player 0.10.88 - new features

## Low data mode (Settings > Downloads & data > LOW DATA MODE)
- On/off switch, plus "Only on mobile data" (default on: switches itself off on Wi-Fi).
- Caps streams at ~480p / 1.5 Mbps when the stream offers lower qualities (HLS/DASH),
  in both players; shorter read-ahead buffer for movies/episodes; smaller TMDB artwork.
- Single-quality streams (most live TS channels) cannot be reduced by the app.

## Smart downloads (Settings > SMART DOWNLOADS)
- Pause downloads while watching (default ON): downloads stop with their partial bytes
  kept when you start any online playback, and resume ~6 s after you stop. Fixes
  "can't watch while downloading" on one-connection accounts. Downloads you paused
  yourself are never auto-resumed. Survives app restarts.
- Download on Wi-Fi only / only while charging / overnight (1 am - 7 am).
- Series page: "Download season…" (a season or all seasons; saved episodes skipped).
- Series page: "Follow series" - checks about every 12 h, notifies about new episodes
  and (switch in Settings) downloads them automatically.

## Live TV (Live TV > selected channel > "Full guide · Catch-up · Record · Remind")
- Full guide including past programmes (Xtream sources: provider archive table).
- Catch-up: ▶ marks archived programmes; "Start over" for the programme on now.
- Record: now (until the programme ends) or scheduled; files appear in
  Downloads > Live TV recordings (play / delete) and are included in backups.
- Reminders: notification 2 minutes before a programme.

## Player
- Skip intro (series): button in the first 4 minutes; learns each series' intro end
  from your skips/seeks and jumps exactly there on later episodes. Switch in Settings.
- Auto subtitles: when a title has no subtitle, the best OpenSubtitles match in your
  subtitle language is downloaded and enabled automatically (needs your key). Switch in Settings.

## TMDB
- "Watch trailer" (YouTube) on movie and series pages.
- "More like this": TMDB recommendations that exist in YOUR sources are tappable.
- Ratings were already shown and remain.

## Profiles (Settings > Security & privacy > Profiles)
- Up to 5 profiles, each with its own Continue Watching / resume points.
- Kids profile hides adult-named categories/titles; leaving it asks for the parental PIN
  (when one is set). Favourites remain shared.

## Backup
- Backups now include the new settings, followed series, intro markers, profiles and
  every profile's history (recordings were already included).

## Already present before this version (verified, unchanged)
- Continue watching, auto-play next episode, parental PIN/locked categories,
  app lock, encrypted backup & scheduled backups, TV-style EPG grid on TV.

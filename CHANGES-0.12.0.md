# AUREA IPTV Player 0.12.0

Install it over 0.11.1. There's no need to clear data: the update repair runs on first launch.

## Sources
- **Check source** (long-press a source, then Check): shows whether login worked, the account expiry date and days left, connections in use out of your limit, the account status, item counts, and how many guide programmes are loaded.
- **Expiry warnings:** you get a notification 7, 3 and 1 day before a subscription ends. This works for Xtream and Stalker, where the provider reports an expiry date.

## Live TV
- **Backup channels:** if a channel fails, AUREA looks for the same channel on your other sources. It matches in this order:
  - a link you've used before;
  - the same guide ID;
  - a cleaned-up name with the same country, which also handles SD/HD/FHD/4K variants and names like "ZZee TV".
- What happens next depends on the match:
  - a strong match (link, guide ID, or the same programme on air now) switches on its own;
  - a likely match asks you first, and AUREA remembers your answer.
- You can turn this off in Settings, Playback, Backup channels.
- **Catch-up for M3U playlists** that advertise it (catchup / catchup-source / timeshift tags). Past programmes in the guide can now be played.
- **TV guide grid button** in the Live TV header.
- **Recent channels** strip under the preview.
- **⇄ button** on the preview jumps back to the previous channel.

## Movies & series
- **✓ watched marks** on episodes, plus a progress bar and minutes left on unfinished ones. Long-press an episode for "Mark as watched / not watched" or "Mark all earlier episodes watched".
- **Next episode in 10 s** prompt at the end of an episode, with Play now and Cancel buttons.
- **Continue watching:** long-press now offers "Mark as watched".
- **Two new sorts:** Top rated and Release year. These only work where the provider sends ratings or years; titles without them go to the end.

## Player
- **Volume boost** (+50 % / +100 %) for quiet streams, in both players.
- **Audio delay** to fix lip-sync, in the VLC player.
- **Screenshot** saves the current frame to Pictures/AUREA.
- **Per-series audio and subtitle choice:** pick a language once and every episode of that series uses it.

## Downloads
- **Delete downloads after watching** (optional): finished downloads are removed 12 hours after you watch them.

## Privacy & storage
- **Kids profile:** creating one asks you to set a parental PIN if you don't have one yet. Adding profiles from a Kids profile now needs the PIN.
- **Storage used** page (Settings, Downloads & storage). It shows space used by downloads, artwork, the TV guide, temporary files and the catalogue, with clear buttons for the parts that rebuild themselves.

## Reliability
- Crash reports now go into the App log: the screen you were on and the code location. No personal data or credentials are recorded.

## Not in this version
- Channel number keypad: kept for the TV app.
- Pausing and rewinding live TV: this needs local recording of the live stream, so it's planned separately.
- Saving downloads to an SD card: existing downloads would need to be moved safely first, so it's planned separately.
- Choosing download quality, and grouping duplicate titles as versions: planned.
- Audio delay in the built-in (Media3) player: Media3 doesn't support it. Use the VLC player for lip-sync fixes.

## Fixes
- Casting stopped when you left the app: while the phone streams to the TV (provider streams and downloads), a "Casting to TV" notification now keeps the stream going in the background and with the screen locked. It has a Stop casting button and closes by itself when casting ends.
- Nothing playing on the TV: if you opened a title while already casting, it also started on the phone. That opened a second connection to the provider, so accounts with a one-connection limit dropped the TV stream. Now the title goes to the TV only.
- App log no longer shows request headers that some playlists attach to stream links.
- Stalker Live TV categories disappearing: refreshing the Movies/Series directory was deleting the Live TV category list, because both are stored in the same table. That no longer happens. If the list is already missing, Live TV fetches it again from the portal automatically.
- Live TV showing no channels (seen with Stalker): a saved category or source filter that no longer matches the provider (for example after the portal renumbers its genres) is now reset to All channels automatically.

## Update repair (runs once)
- Live TV source and category filters are reset to All channels.
- Finished items in your watch history get ✓ marks straight away.

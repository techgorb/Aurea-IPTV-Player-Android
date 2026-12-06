# AUREA IPTV Player 0.11.1
Install over 0.11.0. The update repair runs automatically, so there's no need to clear data.

1. **Casting**
   - **Seeking on the TV no longer loads forever.** When the provider refuses the TV's new request (the old connection is still closing on 1-connection accounts, or a Stalker link only worked once), the phone relay waits and retries, and fetches a fresh link once.
   - **Phone remote while casting (YouTube-style):** device name, −10 s / play-pause / +10 s, a seek bar, TV volume and Stop casting. Works in both players.
2. **Mini player:** background play is now on by default, so the Spotify-style bar appears whenever you browse while something plays. Tap it to return to the preview. It can be turned off in Settings › Playback.
3. **Android Auto sound:** both players now request media audio focus. Without it, Android Auto keeps the car on its own source.
4. **TMDB**
   - **New title cleaner:**
     - learns each provider's own labels from its catalogue (any word or language);
     - keeps the most title-like part of "A - B" names;
     - turns "part 2 of 2" into "part 2" and uses the year as a filter.
   - **Fewer searches:** at most 6 per title, usually 1–2, instead of up to 24.
   - **Sequel numbers:** a different part or sequel number (Part 1 vs Part 2) rules a result out.
   - **"Wrong or missing? Fix match"** on movie and series pages lets you search and pick the right title; your choice is remembered.
   - Old automatic matches are cleared once, so titles are re-matched.
5. **Download time slot:** choose your own start and end time (Settings › Downloads).
6. **Auto subtitles (on by default):** if the stream has its own subtitles they are switched on; if not, one is downloaded from OpenSubtitles, which needs an API key.
7. **Subtitle sync:** a small − / + pill floats over the playing video. Tap for 100 ms, hold for 500 ms, tap the value to reset; it hides itself after a few seconds.
8. **Aspect ratio:** tap the icon to cycle Best fit → Fill screen → Stretch → 16:9 → 4:3 → 21:9, with a short label on screen. The aspect menu is gone.
9. **New player features:**
   - picture-in-picture when you press Home (can be turned off in Settings › Playback);
   - pinch to fill or fit the screen;
   - sleep timer;
   - screen lock.
10. **Compatibility:** M3U playlists that name their own TV guide (url-tvg / x-tvg-url) now set and import it automatically.
11. **Updates:** this release adds migrations for the aspect setting and the TMDB cache.
12. **Screens:**
    - Settings › Subtitles redesigned: Automatic → Language → Look → OpenSubtitles (key and account in small dialogs).
    - Player menu: Sleep timer and Lock screen added; the aspect menu removed.
13. **Subtitle settings:** see item 12.
14. **Source counts**
    - Each source shows "live · movies · series" on its own small line.
    - Stalker uses the portal's real totals and spots portals that report pages instead of titles; until the totals are known it shows "counting…".

# AUREA IPTV Player 0.10.94
Includes everything in 0.10.91–0.10.93.

1. **Live TV:** coming back from full screen to portrait no longer leaves a blank strip at the top. The screen now pads itself from the real system-bar sizes instead of toggling full-screen flags.
2. **TMDB:**
   - TMDB now switches on automatically when a key is saved (before, it stayed off until you turned it on separately).
   - Saving the key now tests it and tells you if TMDB rejects it.
   - When nothing is found, the reason is shown (key rejected, can't reach TMDB, too many requests).
   - Matching is slightly less strict, for remakes and sequels.
   - Every lookup is recorded in the App log.
3. **Live categories menu:** categories show immediately from the library. They no longer wait for a slow Stalker portal check, which could leave the menu empty.
4. **Keyboard:** fields near the bottom (password, MAC address) now scroll above the keyboard instead of being covered. The tab bar hides while typing.
5. **Add source:** rotating the phone no longer clears the form or restarts it part-way.
6. **Mini player:**
   - Background play was quietly switched off for anyone who had enabled it per category before 0.10.90, which is why the mini player disappeared. Those settings are honoured again.
   - The mini player is now full width, with play/pause and close buttons.
   - Tapping it on Live TV returns to the Live preview without stopping playback. On a movie or episode it returns to the player.
7. **Home order:** featured card → Continue watching → Offline content → Recently added movies and series → **You may like** → Favourites → Recently played.
   - The featured card is now wide, with the title over the picture, and uses the TMDB backdrop when one is available.
   - "You may like" uses TMDB recommendations for titles you've watched. It only shows titles that exist in your own sources.

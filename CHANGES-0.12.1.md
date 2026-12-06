# AUREA IPTV Player 0.12.1

Install it over 0.12.0. There's no need to clear data. After updating, every source refreshes once in the background, so M3U playlists get sorted again.

## APK size
- The APK is much smaller. Two causes:
  - The video engine (VLC) was included four times: for 64-bit phones, 32-bit phones, and two kinds of PC emulator. Only the two phone/TV-box copies are kept now.
  - Those engine files were stored uncompressed. They're compressed now.

## Casting
- **TV stopping and the phone taking over.** When the TV connection dropped, even for a moment, the phone started playing straight away. That opened a second connection to the provider, which ended the TV stream for good on one-connection accounts. Now:
  - The app waits 8 seconds for the TV to reconnect.
  - If the TV comes back, it carries on.
  - If it doesn't, the phone shows "Casting ended · tap ▶ to continue on this phone". It never starts playing by itself.
- **Auto next episode while casting.** When an episode finishes on the TV, the phone shows the 10-second "Next episode" prompt and the next episode plays on the TV.
- The App log now records why the TV stopped (finished / error / stopped / replaced), to help diagnose future problems.

## M3U playlists
- **Live channels wrongly shown as movies and series.** Channels with stream links (.m3u8 / .mpd / .ts) are always Live TV now, even when their group is called "Movies" or "Series". This matches TiviMate. For example, the iptv-org US list now gives about 1,500 live channels and 2 movies, instead of about 1,200 live channels plus fake movies and series.
- **Importing a playlist file failing.** AUREA now keeps its own copy of the file you pick, so it no longer depends on the file app allowing long-term access (Downloads, Drive, WhatsApp, file managers). The copy is deleted when you delete the source.

## Live TV
- **Landscape opened to a blank screen.** The channel list now shows straight away, with search, categories and the source filter. Use ☷ to hide or show it.
- **Landscape full-screen button.** ⛶ is now in landscape too and opens the full player, with brightness/volume swipes, tracks and Cast.
- **Guide button** now turns the screen to landscape, showing channels with their programme timeline. It used to open an old TV-style screen with no categories and an old player.
- **Categories disappearing after disabling and re-enabling a source.** The category list now rebuilds right away when you come back to Live TV.

## TMDB
- If TMDB has no key or is switched off, the details screen now says so and links to the setting, instead of showing nothing.
- "Wrong or missing? Fix match" checks for a key first and can no longer close the screen.
- Series names ending in "S01" or "Season 2" are now cleaned before searching.

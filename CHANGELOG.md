# Changelog

Release notes for Aurea IPTV Player, newest first. Each published APK uses its version's section.

## 0.27.35
- Phone player, subtitle sync: holding + or − keeps changing the timing (0.1 s steps at first, then 0.5 s steps), as holding Up/Down does on the TV remote. A tap still moves it by 0.1 s. Before, holding made one 0.5 s jump and stopped.

## 0.27.34
- TV Live: back from full screen, the preview window no longer shakes. The TV's Qualcomm video decoder, moved from the full-screen surface to the preview window while running, kept showing an old frame between new ones. On TV, Live playback now starts the decoder afresh when the picture moves to another surface (Media3's own remedy for such decoders): the picture pauses briefly on the switch, then plays smoothly. Films, series and phones are unchanged.

## 0.27.33
- Series page: the Play / Resume / Next episode / Watch again button shows only the season and episode number (e.g. "Resume · S02 E01"), not the provider's episode name, which repeated the series title.

## 0.27.32
- TV full-screen Live channel list goes round: Up on the top row goes to the last channel, Down on the last channel to the top. Before, both fell sideways into the schedule pane.
- TV full-screen series: Down while watching (controls hidden) brings up the row of episodes, as Down from the buttons already did.
- TV full-screen episode row: Right on the last card now goes round to the first (Left on the first already went to the last). A general rule that holds Right at the end of rows of titles had stopped it.

## 0.27.31
- TV lists that keep the selection in the middle (Live TV and Movies/Series categories, channel lists): holding Up/Down no longer makes the list leap about. A glide still under way is stopped before the list jumps to the next row; category lists use a short glide of their own that can be stopped.
- TV Movies/Series categories wrap round through the search, as on Live TV: Down on the last category goes to Search, Up from Search goes to the last category.

## 0.27.30
- Adding or editing a source: while it saves and imports, a moving progress bar shows, the step it is on is shown larger in white, and the button reads "Importing library…" (or "Saving…"). Before, only the buttons dimmed and a small grey line changed, so it was unclear whether anything was happening.

## 0.27.29
- Live (VLC): quick channel up/down no longer opens a stream for every channel passed. The first press tunes at once; further presses within a moment only move the banner, and the channel you stop on is tuned 0.35 s after the last press. Picking from the list or by number is unchanged.
- Live TV category list: kept in memory and reused while a quick check on the category tables still matches (it took 0.4-1.6 s on every open).
- Home: background TMDB rows and recommendations wait until the app has been open about 6 s, so their library lookups and portal search don't compete with the first screen. Saved rows still show at once.

## 0.27.28
- TV guide: Right stops at a channel's last programme instead of moving on through empty hours (on rows with no programme information nothing changed on screen, so the remote seemed stuck), and Left goes straight back to the channel names when there is nothing earlier.
- Home search: a long results row keeps loading as you move along it (a page at a time, five posters before the end) instead of a "More … left" tile that had to be pressed.

## 0.27.27
- TV Live TV: the category list wraps round through the search at the top. Down on the last category goes to Search, and Up from Search goes to the last category; Up from the first category still goes to Search.

## 0.27.26
- Live TV: VLC watches for a picture that stops while sound plays. It reopens that channel once with software video decoding and remembers it (VLC_PICTURE_STUCK, VLC_SOFTWARE_VIDEO). A channel moved from Media3 to VLC for a stuck picture also decodes in software. The case was an interlaced SD channel sent as separate fields with no keyframes, which froze the TV's hardware decoder in every player tried (Media3, VLC and another IPTV app); a software decoder plays it.

## 0.27.25
- Live TV: a channel whose picture stays stuck after a second automatic restart (sound playing) is handed to VLC in full screen (LIVE_PICTURE_TO_VLC). Seen on an SD 576-line channel that stayed frozen with both frame splittings.

## 0.27.24
- Movies/Series "All" with several sources showed nothing and took seconds: the A–Z query compared source ids passed as text with a column that had lost its type, so no title ever matched (checked on a 250,000-title test library: 0 rows, now 80 at once).
- Opening a small category is now immediate: its titles are fetched directly and sorted, instead of SQLite reading every title of the type in name order (1.8 s on a TV for a 1-title category). Big categories keep the name-order read.
- Live TV: pressing Back from full screen keeps the same stream. The Live screen came back before the player had handed the channel over, tuned it a second time (a second connection, which one-connection accounts refuse) and left the old player stopped but never released.
- Live TV: a channel whose picture format this device can't decode at all (sound on a black screen, no error) now opens in VLC (LIVE_VIDEO_UNSUPPORTED).
- After an update, the search-index check is skipped when its counts match (it took 21 s and slowed every screen during the update's refresh).
- Stalker: refreshes ask only for the catalogue modules the portal uses (portals on "vod" failed the "movie" and "series" requests every time).
- TMDB: an episode is looked up as its series ("Show (2024) - S01E01 - The Beginning" matched an unrelated show by its episode title), so all its episodes share one lookup; a title with no match is not looked up again for 10 minutes.
- TV: Watch Next is no longer retried (or logged at every start) on TVs that don't have it.

## 0.27.23
- Live TV: a channel that shows no picture (or stops) while seconds of it are downloaded is reloaded with its frames split the other way (LIVE_FRAME_SPLIT_SWITCHED). Most channels mark each frame; a few SD channels (for example 576-line channels with MP2 sound) mark none and needed the old setting.
- Live TV starts after half a second of stream instead of one second, and resumes after 2 s instead of 3 s when it had to wait.

## 0.27.22
- Live TV (Xtream): the picture no longer freezes a moment after a channel starts while the sound carries on. The app's TS reader setting "detect access units" made Media3 turn every frame marker of these channels into an extra empty picture (1,727 pictures instead of 845 on a captured channel); hardware decoders showed about 13 and stopped. Stalker channels arrive as HLS and never used it.
- Live TV: a channel whose picture stops while the sound keeps going is now also restarted automatically (LIVE_FROZEN_RESTART stuck=picture), and the restart rebuilds the decoders.
- Series (Xtream / M3U): episodes are listed by season, as the provider sends them. The season menu shows Season 1, Season 2, … with their episode counts and opens on the first season; "All episodes" is still at the end. Downloads, Watched and Follow still cover every season.

## 0.27.21
- Live TV: an FFmpeg audio decoder is bundled and used first for live channels (AC3 / E-AC3 / MP2 / AAC). Xtream channels froze on their first picture when the device's own audio decoder lacked or stalled on the channel's audio. Films keep the device decoders.
- Live TV: a channel that says it is playing but does not move for 6 s is re-tuned automatically (at most 3 times a minute) and logged as LIVE_FROZEN_RESTART with its audio and video formats. Audio decoder and format are now logged for every stream.
- Live TV: switching channel no longer leaves the previous channel's picture on screen while the new one loads.
- Refresh: the Refresh button's refresh keeps running when you leave the Sources screen to browse or play (leaving the screen used to stop it and throw the half-loaded copy away). A message says when it has finished.
- Refresh: the staged copy is cleared in one step after saving (it kept the refresh going ~30 s longer).
- Movies/Series on TV: the category list always shows every source, each under its own heading. Opening a category of one source made a later reload list only that source (Trial's movie categories disappeared). One source failing no longer empties the list; the number of categories per source is logged.
- Series: "All episodes" is ordered by season, then episode (it listed every season's E10 together).
- TMDB: the same title asked for twice at once is looked up once.

## 0.27.20
- Search: results come from the search index first (searches took from 11 s to several minutes on big libraries and often showed nothing). The index is completed and compacted once after this update and after each refresh.
- Newly added sorting reads a date index instead of sorting every title.
- Live TV (Xtream): only one live stream at a time. A second player could connect while the preview was still streaming, and providers that allow one connection cut the picture after a few seconds.
- Stalker: a portal without separate Movies/Series sections no longer makes the app log in again before every request (5-6 extra requests, about 1.5 s each). A new login goes straight to the portal address that worked.
- Smooth while refreshing: refresh work runs at background priority; movie details, Live TV favourites and the Live category pane no longer read the database on the main thread.
- Xtream refresh: categories that fail get one more try; if a section is still incomplete only that section keeps its previous copy, instead of the whole refresh failing.

## 0.27.19

- **Library refresh writes only what changed.** Each refresh used to delete every title of a source and copy all of them back, then rebuild the whole search index and category links. Now titles are compared with what's saved: only new, changed and removed ones are written, and unchanged titles keep their place. The log line LIBRARY_CHANGES shows the counts.

## 0.27.18

- **Smoother from the first run after an update.** The app now carries a startup profile: Android compiles the screens, lists and player ahead of time when the app is installed, instead of running them slowly and optimising over the following days.

## 0.27.17

- **Home search shows results again on large libraries.** Since 0.27.4, searches could walk every title in name order to test the words, so the results stayed blank for a long time. That shortcut now applies only to browsing.
- **Subtitles no longer cover the player controls or the episode row.** While they show, subtitles move up above them (provider subtitles and downloaded ones).

## 0.27.16

Three database and refresh changes made since 0.26.99 are restored to how 0.26.99 worked:
- Each screen opens its own database connection again (no shared pool, no separate read connection).
- The library refresh no longer pauses briefly while something is playing.
- The library refresh runs as an ordinary background job again (no "Updating your library" notification).

Kept: the fast Movies/Series grid, the faster Live list, freeing space left by downloads, no repeated refresh after updates, episode lists shown at once, and the crash, episode-change and channel-number fixes.

## 0.27.15

- **Episode lists open at once.** A season's episodes were saved to the library before they were shown, and saving waits behind a running library refresh, so even 4–5 episodes could take a long time. They now show as soon as the portal sends them and are saved in the background (series page and the player's episode row).

## 0.27.14

- **Changing episode works again** (player buttons and the episode list). Since films and episodes open in the regular player first (0.27.2), it looked each chosen episode up again in the saved library. Stalker episodes fetched from the portal often aren't saved there, so it stayed on the current episode. It now plays the episode it was given, as VLC does.

## 0.27.13

- **Smaller sources are quick again.** Since 0.27.4, the A–Z grid of several sources walked one list of every source's titles, including a big source that wasn't being shown, so small portals got slow. That walk is now used only when the sources shown hold most of the titles.

## 0.27.12

- **No more database rebuild after refreshes.** Since 0.27.6 a refresh could be followed by rebuilding the whole database (about 800 MB on a large library). While it ran, nothing could be saved, so Stalker portals were slow to show categories and titles. Removed: the database reuses its free space by itself.
- **Log:** Stalker portal requests slower than 1.5 s (SLOW_PORTAL_REQUEST) and screen reads slower than 0.4 s (SLOW_READ) are recorded, to tell a slow portal from a slow app.

## 0.27.11

- **Screens no longer wait for the library refresh.** Since 0.27.2 every screen shared the refresh's database connections, so with a big source on, lists and menus waited for the import (the Live list froze for 5 s). Screens now read through their own connections and never wait for the refresh.
- **Live list:** favourite marks are read in the background instead of while each row is drawn.
- **Number keys in full screen** use the numbers shown in the Live list. Before, the player counted channels differently and found no channel (or another one) on Stalker portals.
- **Log:** every buffering spell in full screen over 1.5 s is recorded (BUFFERING_SPELL), with how long it took and how much was already downloaded.

## 0.27.10

- **Changing channel on accounts that allow one stream:** when the provider refuses the new channel (401/403) because the previous channel's connection is still closing, the player asks again after 1.5 and 3 seconds instead of failing.
- **Fixed:** after changing channel in full screen, a switch to VLC showed the first channel's name and saved it in history instead of the channel playing.

## 0.27.9

- **Cancelled downloads now free their space.** The download kept writing for a moment after Cancel, and that data was never deleted. It is now removed when the download stops, and a clean-up runs after every cancel too, not only at start. Failed downloads still listed for retry keep their data so a retry can continue.

## 0.27.8

- **Live TV no longer stays frozen.** A channel that stopped while many seconds were already downloaded (the picture stuck, "buffering" forever) is now reloaded after 4 seconds, in the preview window and full screen. If it freezes again within two minutes in full screen, the channel switches to VLC. Each freeze is logged with the decoder's frame counts (LIVE_STALL_RECOVERY, LIVE_PREVIEW_STALL_RELOAD).

## 0.27.7

- **Frees space left by old downloads.** Downloads that were cancelled or removed could leave their data behind (1.26 GB on one TV whose Downloads screen was empty). On start, while no download is queued or running, data that no download refers to is deleted (ORPHAN_DOWNLOAD_DATA_REMOVED in the app log).
- The storage report (STORAGE_REPORT) is now also written after every update.

## 0.27.6

- **Library refresh can finish on big libraries.** It now runs as a quiet foreground job ("Updating your library"), so Android no longer cuts it off after about 10 minutes and it no longer restarts on every launch.
- **Smaller database.** Half-imported copies from cut-off refreshes (615,000 rows on one library) are removed at the start of each refresh. After a refresh, a database with over 150 MB of empty space is rebuilt smaller while nothing is playing.
- **Fixed:** the clean-up after an app update could wipe a refresh that was importing at that moment.
- **Update file removed after install** (TV: about 65 MB).

## 0.27.5

- **No more endless library refreshes.** Every app update restarted a full refresh, and on very large libraries Android stopped the long refresh and the app started it again, so the TV was almost always busy importing. Now an update refreshes only if the list is older than a day, a running refresh is never restarted, and a source refreshed in the last 30 minutes isn't refreshed again.
- **Live TV list is quick with large sources.** Choosing one category no longer reads through every channel of every source.
- **Live channels recover from freezes.** If a channel shows "buffering" while many seconds are already downloaded, the player jumps back to the live point, and reloads the channel if that happens again.
- **Smaller cache.** The old film cache (up to 384 MB), unused since 0.27.2, is deleted. The app log now lists what takes space (once a day, STORAGE_REPORT).

## 0.27.4

- **Movies and Series grids fill quickly on very large libraries.** With several sources, every page of posters sorted the whole library (250,000+ titles) again, so the grid sat on grey cards. A–Z pages are now read in order from a new index. Opening a category now collects that category's titles first instead of checking every title. The index is built once, in the background, the first time 0.27.4 starts; that can take a few seconds.

## 0.27.3

- **Fixed a crash on TV in Movies and Series:** pressing the remote while the poster grid itself was selected (for example while posters were still loading) could close the app.

## 0.27.2

**Films open in Media3 first**
- **Movies and episodes now play in Media3 first**, the device's own video pipeline (smoothest for 4K/8K). VLC takes over automatically if Media3 reports an error or shows no picture within 25 seconds. Live TV still opens in VLC first.
- **4K/8K in Media3:** the player used to buffer 60–90 seconds ahead, whatever the size. For a 4K/8K remux that is 0.5–1 GB, more memory than a TV box has. It now buffers up to 50 seconds within a memory budget (96 MB on TV). Films are also no longer copied into a disk cache while they play.
- **No more flicker when a film opens:** the app no longer opens its Media3 screen and then VLC on top of it.

**Large libraries**
- **Screens no longer freeze while a big source refreshes.** Each screen used to open its own database connection, which had to wait for the refresh's writes (4 seconds in one log). The app now opens one shared connection in the background at start-up.
- The freeze line in the app log now names the app code that was waiting.

## 0.27.1

**Smoother playback on large libraries**
- **Leaving a film no longer freezes the app.** Closing the VLC player used to wait for the stream to stop on the screen thread, once for 18 seconds. The player now closes at once and finishes stopping in the background.
- **Match frame rate (TV, on by default).** Films switch the TV to a matching refresh rate (24p films at 24 Hz, 25 fps at 50 Hz), so motion is even instead of juddering. The screen may go dark for a moment as a film starts. Turn it off in Settings › Playback.
- **A library refresh steps aside while you watch.** Importing a very large source (250,000+ titles) now pauses briefly between batches while a video plays, so it doesn't take processor time from the picture.
- **Better app log for playback problems:** each request the player makes through the app's relay (what the provider answered, how much arrived, how it ended), and dropped video frames with the frame rate, screen refresh rate and whether a refresh was running.

## 0.27.0

**Finding freezes on large libraries**
- **The app log now records freezes.** If the screen stops responding for more than 2½ seconds, the log notes the screen and what the app was busy with, and how long it lasted.
- **The app log now says why the app was stopped last time** (out of memory, not responding, a crash in the video engine), on the next start. Before, those left no trace.
- **Privacy:** the app log no longer shows your provider's server name, only that a server was used.

## 0.26.99

**Fixes from the app audit**
- **TV Settings: one highlight only.** Pressing OK on a row no longer shows a second grey press shade under the selection. Phones keep their touch ripple.
- **TV update: Cancel is no longer selected by itself.** After choosing Update, the download popup selects nothing, so an extra or long OK can't stop the update. To cancel, press an arrow or Back to select Cancel, then OK. The update popups now use the app's TV style.
- **VLC player while casting:** the subtitle menu has "Subtitle settings" instead of the old "Subtitle timing". The phone's More menus no longer list "Subtitle timing" twice.
- **Phone bottom bar:** tab names shrink slightly on narrow phones instead of being cut off.
- Errors when loading seasons, episodes, or refreshing and deleting sources are now recorded in the app log.
- Removed unused code: an old Movies/Series screen (about 650 lines) and other leftovers.

## 0.26.98

- **Player: every title starts in Best fit**, showing the whole picture in its own shape, in both players. A size you pick with the picture-size button (Fill, Stretch, 16:9…) lasts only for that playback. Before, the last size you picked stayed for everything.

## 0.26.97

- **TV: Home in the side menu works while you're on Home.** After a search (smart or AI, results or none), choosing Home now ends the search and goes back to the top of Home. Before, it only closed the menu, because Home was already the open tab.
- **Search no longer leaves the previous title's backdrop on screen.** It goes as soon as a search runs, even when nothing is found.

## 0.26.96

- **Home from the menu now ends a search** (an AI search too) and goes back to the top of Home, on TV and phone. Before, it stayed on the results, so choosing Home seemed to do nothing.

## 0.26.95

- **Home, "Recommended for you": the reason is now under the title** ("Because you watched X", like "10% watched" in Continue watching) instead of a label over the poster.

## 0.26.94

- **Series no longer shows Movies categories (and the other way round) right after an update or a refresh.**
  - Stalker: a category whose saved titles are all movies stays out of Series, and the other way round, even before the portal's categories are checked again. Categories with both stay in both.
  - Xtream / M3U: a category's name is no longer filled in from the other list. Movies and Series can share a category number, so Series briefly showed Movies names.

## 0.26.93

**Favourites**
- **New Favourites screen in the menu** (side menu on TV, bottom bar on a phone). It has one row each for Movies, Series and Live TV from every source, newest first, scrolling sideways. A backdrop at the top shows the selected title with its year, rating and story when TMDB knows it. Press and hold a title for its options, for example to remove it from favourites.
- **Movies and Series have a "Favourites" category** at the top of the category list, sorted with the same Sort options as other categories.
- Live TV already had a Favourites category. Its channels show the same programme guide as any other category.

## 0.26.92

**Subtitle timing panel (player)**
- **Stays open until you close it**, with an **×** at the top (Back on a remote). It used to close by itself after 5 seconds, before you could tell whether the timing was right.
- While it's open, the remote's **Play/Pause, rewind and fast-forward keys** still work on the video. On a phone, tap the video as usual. (No play button in the panel itself.)

## 0.26.90

- **"Top rated Hindi movies" now includes every top-rated film your provider has dubbed in Hindi** (Hollywood, South Indian, Korean…), not only South Indian ones. It's the same for the other languages you pick, except English. In Settings the choice is now just "Hindi + Hindi dubbed".

## 0.26.89

- **Subtitles menu: the downloaded subtitle's row is no longer filled yellow** (the ✓ and its title colour show it's in use), so you can see whether the row or its × is selected. The × turns solid red with a white × when selected.

## 0.26.88

- **TV Home: Left on the first poster of any row opens the side menu** (it could land on a poster in another row instead).

## 0.26.87

**Subtitles menu (player)**
- **Simpler list:** OpenSubtitles, Choose subtitle file, Subtitles off, the stream's own subtitles, your downloaded one (if any), then one **Subtitle settings** entry at the end (timing, size, colour). The repeated "Subtitle settings" and the extra "Subtitle timing" are gone.
- **× deletes the downloaded subtitle and its row goes at once.** It used to stay on screen as if nothing happened.
- **A subtitle you deleted is not downloaded again by itself** for that title (with "Download subtitles automatically" on, it came back on every play). You can still search OpenSubtitles yourself.

**Home**
- **"Recommended for you": each poster says which watched title it's like** ("like Mirzapur").

## 0.26.86

**Home rows**
- **One "Recommended for you · based on what you've watched" row** replaces the separate "Because you watched …" rows and "Top picks for you". It takes picks from your recent titles in turn, most recent first, so no single title fills it.
- **Top rated rows in your languages.** New in Settings › Library & artwork: **Preferred content languages** (Hindi, English, Gujarati, Marathi, Tamil, Telugu and more). Home gets a "Top rated Hindi movies", "Top rated English movies" … row for each language you pick: TMDB's highest-rated films in that language that your sources have. Smaller film industries count with a lower vote bar, so their rows aren't empty. A row only shows with at least 6 titles.
- **Hindi includes South Indian films dubbed in Hindi** (Telugu, Tamil, Malayalam, Kannada), when your provider's copy says it is Hindi in its title or category ("Pushpa (Hindi)", "Hindi Dubbed"…). They are mixed in with the Hindi originals.
- Built in the background and saved, like the other TMDB rows; changing the languages rebuilds them.

## 0.26.85

- **Actor / director page: the selection stays where you are while their titles load.** As more of their movies and series are found, the selection stays on the same poster, at the same spot, instead of jumping to the biography.

## 0.26.84

**TV**
- **Home search opens like Movies, Series and Live TV:** the magnifying glass left of the clock grows into a small search box right there (not a full-width bar). Results fill Home as before.
- **Title pages: the button's name shows under that button.** "Open with", "Mark watched" and so on are centred under the selected round button instead of under Play.
- **Side menu download bubble: Stop shows "Cancelled"** under the title for a few seconds, then the bubble goes.

## 0.26.83

- **TV side menu download bubble: smaller, on one line.** A smaller ring, the title with speed and time left, and small Pause / Stop buttons beside them. When the size isn't known yet, it shows how much has been saved.

## 0.26.82

**Downloads**
- **Pause now stops the download at once** (it kept going before). The part already saved stays, and Resume carries on from it.
- **Download button: just a short "Downloading…" note**, no dialog to close.
- **TV side menu: the download in progress at the bottom**, like a browser's download bubble. It shows a ring with the percentage (also in the slim icon strip). With the menu open it adds the title, speed and time left, and round Pause / Resume and Stop buttons (Down from the last menu option).

**TV search, the same on every screen**
- Movies, Series and Live TV now have the same magnifying glass as Home, just left of the clock. It grows into the search box and shrinks back when you leave it empty. Sort (Movies / Series) and the guide options (Live TV) sit left of it, in the same dark round style. Up from the top row of posters selects it.

## 0.26.81

**TV**
- **Old backdrop no longer stays on an empty category.** Movies / Series: opening Downloads, Recent or any category with nothing in it clears the last title's picture and details.
- **"View downloads" no longer opens the side menu by itself.** Only Home, Live TV, Movies and Series open the menu on their own (when they have nothing to select); pages opened from them never do. Left at the left edge still opens it.

## 0.26.80

**Phone player, portrait (video on top, details below)**
- **Series: the season's episodes right under the title,** as a list with a picture, number, name and short summary. The playing one is marked, and season chips sit above when there are several. Tap an episode to play it. Long seasons show 30 at a time, with "Earlier episodes" / "More episodes". Names and summaries come from TMDB where the provider only numbers the episodes.
- **Movies (with TMDB set up): "In this film series"** lists the other parts that are in your sources, in release order, marked "Sequel · next", "Prequel · before" and so on. **"More like this · in your library"** follows. Tap one to play it in place.

## 0.26.79

**Downloads**
- **Cancel download stops the download at once.** The transfer checks for a cancel at every step (also for HLS / segmented downloads), and anything written after the cancel is removed. The row leaves the list as soon as you press Cancel.
- **Clearer buttons on each download:** "❚❚ Pause" while it downloads or waits, "▶ Resume" when paused or interrupted, "↻ Retry" after it failed, and "✕ Cancel download". On TV they sit at the start of the row, under the progress bar, and are larger.
- **The side menu no longer opens by itself while a download runs.** It only opens on its own for a screen that stays empty, before you have pressed anything.

## 0.26.78

- **Player: the selection stays on the progress bar while seeking, from the very first seek.** Left / Right never move it off the bar. If it slips away without Up, Down, OK or Back (the video reloading after the seek, a button reappearing), it goes straight back.
- **Player menus: the × (delete) beside a downloaded subtitle can be reached with the remote.** Right from the row selects it, Left goes back. The ✓ only marks the subtitle in use.

## 0.26.77

- **Series no longer lists movie categories while categories are being sorted (Stalker).** A category whose name says Movies, Film or Cinema is kept out of Series straight away; one that says Series, Show or Season is kept out of Movies. Names that say neither stay in both until their titles are checked.
- **Home from the menu: Left opens the menu and it stays open.** It used to close again by itself when pressed soon after arriving.

## 0.26.76

- **Home: the magnifying glass beside the clock grows into the search bar** (one short animation) instead of a separate box appearing.
- **Side menu: only the selected option is highlighted.** Options left highlighted from earlier (e.g. Search and Series) lose it. Home from the menu always closes the menu and starts at the top.
- **Player episode row wraps round:** Right on the last card goes to the first, Left on the first goes to the last. Holding the key stops at the end.
- **Movie page: Up from Watch trailer goes to Play.**
- **Movie page: after watching part of a movie, Play becomes Resume and Start over appears,** as soon as you come back from the player.

## 0.26.75

**Series**
- **The selected episode's name and summary are shown above the episode row,** so they are on screen with it. The name is TMDB's where the provider only numbers the episode. The summary is TMDB's, else the provider's own.

**Player (TV, series)**
- **Down from the buttons, or the Episodes button, opens the episode row** under the controls. A small "⌄ Episodes" hint under the buttons says so.
- **Episode names come from TMDB** where the provider only says "Episode 4", with TMDB's picture where the provider has none.
- **"Previous season" before episode 1 and "Next season" after the last episode,** only when there is one. The row stops at its ends and does not wrap round.
- **Long seasons (daily shows with 1000+ episodes):** 60 episodes at a time, with "Earlier episodes" / "Later episodes" cards at the ends.

**Search**
- **Results no longer redraw under the selection while more arrive.** The new ones are added when you go back up to the search box.
- **Home on TV: a magnifying glass beside the clock opens the search bar.**

## 0.26.74

**Side menu**
- **Choosing a screen in the side menu (Home, Movies, Live…) and coming back no longer leaves the selection on the menu.** Before, it sat on the option you had opened (e.g. Movies). Home from the menu opens at the top of Home.
- **Right from the menu goes one step back: to the category list, with the current category selected.** It no longer jumps straight to a channel or poster.

**Live TV**
- **Live opens with the category list out,** on the category you were last watching (else All channels).
- **Full screen from the preview (double OK): the controls time out by themselves.**
- **The selection no longer jumps to the guide's ⋮ button** when the channel list refreshes.

**Player**
- **Closing a player menu puts the selection back on the button that opened it,** not on the Back arrow at the top.
- **Progress bar: the selection stays on it while you seek,** even after the controls hide and come back.
- **Down from the progress bar goes to Play / Pause.**
- **Subtitle timing is a small control at the right edge:** + on top, the time in seconds in the middle, − below. It is selected as soon as it opens. Up / Down change it, OK resets it, Back closes it.
- **More options (⋮) no longer repeats what the buttons do:** Audio, Subtitles, Subtitle settings, Subtitle timing, Playback speed and Episodes. Subtitle settings are under the Subtitles button.
- **Playback speed is for that video only.** Other videos start at normal speed.

**Library and Settings**
- **A title watched over 95% leaves Continue watching** (it stays in Recently watched), on Home and on the TV home screen.
- **Refreshing a source shows a small spinner and its step under the source** instead of a pop-up. Press Refresh again to stop it.
- **Settings: one highlight at a time.** The row that opened a pop-up no longer stays highlighted beside the pop-up's own selection. Rows lose the arrow on the right and the box around the icon.

## 0.26.73

- **TV: Settings is a pane on the right again, with the screen you were on still showing beside it.** The TV app's own setup was missing the see-through style for Settings and its pages. Android then treated Settings as a full screen and stopped the screen behind it, so the left side went black (posters, the player, everything). The posters and the playing channel now stay in view behind the pane.
- **TV: Home in the side menu opens Home at the top,** not on the row you last browsed. Coming back from a title still returns to that title.

## 0.26.72

- **TV: the screen behind Settings stays in view.** Opening Settings from the side menu left the menu's dimming on, with the panel's own dimming on top, so posters and the player behind went black. The menu now closes first, and the panel dims only lightly.
- **TV: closing a pop-up (an API key, a limit, a choice) puts the selection back on the row that opened it,** not the row below.
- **TV Settings › Data usage: setting a limit keeps the page where it was.** It no longer jumps to the top.

## 0.26.71

- **TV Live and Movies / Series: the category list sits right at the left edge.** No more empty strip beside it until Left opens the menu. The menu slides in over it.
- **TV: back from the side menu, the selection lands on the screen again** (the category list you came from), never on nothing.
- **TV Settings: a row with a switch is one stop.** OK flips it; the switch is no longer a second, separate stop.
- **TV Settings: sliders (e.g. subtitle background opacity) keep Left / Right** to change the value instead of jumping to another row.
- **TV Settings › Add source: Right in a text box stays in the box** instead of dropping into the field below.
- **TV Movies / Series: a list refresh keeps the selected title selected.** The selection no longer flicks to the search box and back.
- **TV: an arrow key can never leave nothing selected.** If the selection is lost, it goes back where it was.

## 0.26.70

- **TV Movies / Series: Down goes past the 2nd row, in the rows of "All" and in a category's grid.** Only about one row fits on screen, so the next-but-one row was never drawn. Moving down scrolled the selected row away, and Android handed the selection to Search. The list now draws a row ahead, off screen, so the row you move to is always there to select.

## 0.26.69

- **TV Movies / Series: fast Down through the rows no longer jumps to the search box and back to the first title, and the rows keep going down past the 2nd.** The next row is selected before the list scrolls, so the selection is never dropped off screen. A key pressed while a row is still coming in waits for it.
- **TV Live: full screen from the preview (double OK): the player controls hide by themselves again.** The stream was already playing, so the "started" event that starts the timer never came.

## 0.26.68

- **TV player, channel schedule: holding Down (or Up) stays in the schedule** and stops at its last (or first) programme. It no longer jumps out to the categories.
- **TV Movies / Series grid: holding Up or Down goes title by title and stops at the top or bottom row.** It no longer jumps to Search and back to the first title.

## 0.26.67

- **TV: coming back from the side menu always selects something.** In Live TV and Movies / Series it goes back to the category list, even after that list has slid away.
- **TV: the update window's buttons are reachable with the remote.** The selection starts on Download, and any arrow key brings it back to the buttons.

## 0.26.66

- **TV: Left opens the side menu only when there is nothing more to the left.** It no longer opens by itself when Left in Live TV should go to the channel categories. From the Live and Movies / Series category list, Left now opens the menu every time.
- **TV: the menu no longer flashes open while a screen is still loading.**
- **TV updates:** the update window starts on Download. After you allow "Install unknown apps" or "Display over other apps", pressing Back carries the update on by itself.

## 0.26.65

- **TV Movies / Series: Left / Right no longer bounce the rows up and down.** A poster was slightly taller than the grid's visible area, so each move re-scrolled the grid. Now the selected row always sits at the top of the area (the next one peeking below) and moves only with Up / Down. Same rule for the stacked rows of "All".
- **TV: the highlight on posters is much stronger**, so the selected title is easy to see over its picture.

## 0.26.64

- **TV Settings panel fixes.** One highlight on the selected row (the row's own focus shade drew a second, differently shaped one). The dimmed area beside the panel can no longer be selected (it showed as a grey block). Left on a settings row no longer opens the menu. Backup, Data usage, Hidden content, Security and Add source open in the panel too, instead of full screen.

## 0.26.63

- **TV Live TV: the category list is hidden while you're on the channels**, so the preview and the guide use the full width. Left from a channel (not inside its programmes) slides the categories (and channel search) out; Right goes back to the channels; Left again opens the menu.
- **TV Settings opens as a panel down the right of the screen**, over the screen you were on (dimmed), instead of filling the screen; its pages open in the same panel. Back closes it and you're where you were.

## 0.26.62

- **TV: the menu is down the left edge, the same on every screen.** It replaces the floating menu at the top. Left at the left edge of a screen (or Back on a main screen) opens it over the screen; Up / Down move through it; Right or Back return to where you were. Up at the top of a screen no longer opens a menu.
- **TV Movies / Series, laid out like a streaming app.** The category list is hidden while you browse, so the posters use the full width; Left from a row's first title slides it out (beside a slim icon menu), Left again opens the menu. "All" shows one row per category, stacked: Up / Down go a whole row at a time and come back to the title you last had in that row; each row shows "n / total". A single category, History or a search shows a grid. Search and Sort are at the top right (Up from the posters).

## 0.26.61

- **TV: no focus border anywhere, only the highlight.** The selected item gets a lighter fill in its own shape (rounded rows stay rounded, round buttons stay round); the white border, which sat slightly off some rows, is gone. Posters still grow slightly when selected.

## 0.26.60

- **TV player: the seek bar shown while skipping back / forward is see-through.** No dark box over the picture any more: just the bar, the time and "+10 s", with a shadow so they read on any picture.

## 0.26.59

- **TV player: seeking back and forth on the progress bar stays on the bar.** While a seek loads, the player briefly reports it can't seek; the bar was switched off for that moment, which took the selection away to another control. On TV the bar now stays on while it's selected (both players).

## 0.26.58

- **TV: Left from Home in the top menu goes into the category list** on Movies, Series and Live TV, on the category you're in. It stayed on Home: the menu's arrow rules stopped at the first tab before the tab's own rule ran; and on Movies / Series it would have gone to the search box (the left-most item) instead of the categories.

## 0.26.57

- **TV Home: the top menu floats over the picture,** as on Movies and Series. It no longer pushes Home down with a dark strip behind it; the picture stays edge to edge.

## 0.26.56

- **TV: a screen redrawing itself no longer pulls the selection back.** Home redraws from time to time (new episodes, recently added, history); each redraw put the selection back on the item it last had, even when you had moved to the top menu, which is why the menu seemed unreachable and the selection jumped by itself. A redraw now leaves the selection alone unless it was inside what was redrawn. Every screen uses the same rule.
- **TV: an Up press that moves nothing opens the top menu,** whatever the screen's layout.

## 0.26.55

- **TV: Up on the top item opens the top menu on Home, Movies, Series and Settings too.** Those pages sat scrolled by a few pixels, which counted as "more above". Only a list with unseen rows above now does.
- **TV: choosing in a pop-up (Source, Activity, sort…) keeps the selection on the row you were on.** When the pop-up closed over a redrawn screen, the selection went to the top.
- **TV clock** sits fully inside its strip on plain screens.

## 0.26.54

- **TV: Up on the top item of Home, Movies, Series and Settings opens the top menu.** The arrow-key rules took Up first and held it at the top item, so the menu never got it (the emulator check confirmed it on those three screens). A list that can still scroll up scrolls first.
- **TV clock, without a band:** screens with a picture (Home, Movies, Series, Live TV, a title's page) run edge to edge with the clock on the picture. Plain screens (Settings, Sources, lists) keep room for the clock in their own colour, so no row or arrow sits under it. Hidden content has no Back button on TV (the remote's Back does it).

## 0.26.53

- **TV: the selection no longer jumps when a screen redraws.** When a list or row was rebuilt (a refresh, coming back, Mark as watched…), the selected item was removed and Android put the selection on the first item of the screen: often the top menu or the first poster. One rule for every screen now puts it on whatever sits where it was.
- **TV player menus: no flicker across options.** A menu chose its selected option up to three times in a row (first, ticked, the one pressed), so the outline flashed over other options. It now decides once.
- **TV top menu: Up from the top of any screen opens it** (Home, Movies, Settings were missed), and **Left from Home goes into the screen's category list.**
- **TV clock:** a soft dark pill, so it reads clearly over pictures and over a list scrolled under it; the channel-number box on Live TV sits just below it.

## 0.26.52

- **TV: edge to edge.** The black band along the top of screens (above the clock) is gone on every screen; pictures run to the top and the clock floats on them.
- **TV Home: back from a title, or after Mark as watched, the arrows carry on from that title.** Home's rows aren't the kind of list 0.26.51 handled, so the selection still went to the first title. Home now remembers the title itself (row and title, not position) and selects it again after every redraw, including when the Recently added rows arrive a moment later. If the title left the row (watched, removed), the one in its place is selected.
- **TV Settings: no more jumping.** Opening a settings page selects its first option (it was left on the hidden list); Back selects the row you opened it from; after saving a key the same option is selected again.
- **TV player menus: no flash outside the menu.** Choosing an option that redraws the menu, or opens or goes back to another, briefly put the selection on the player's buttons behind it (an outline flashed there). It now waits behind the menu.

## 0.26.51

- **Home: back from a title, or after Mark as watched, the arrows carry on from that title.** The selection looked right, but the first arrow press jumped to the first poster of the row: the redrawn row hadn't laid out its posters yet, so the selection landed on the row itself and went to its first poster. The selection now waits for that very poster and goes to it. This applies to every screen that redraws itself the same way.

## 0.26.50

- **Home: back from a title's page, the selection is on that title.** Home is redrawn when you come back; the selection went to the top while the outline stayed on the title you'd opened. Now the selection is on that title (and only it has the outline), so you carry on from there.
- **TV Live TV: no Back button at the top.** The remote's Back key does the same.

## 0.26.49

- **Home: after "Mark as watched" (or favourite, Watch later, hide, remove from Recently played) the selection stays where it was.** Home is redrawn and rows can appear or go (a watched title leaves Continue watching), so the selection jumped to another row; it now goes back to the same row and position.

## 0.26.48

- **Home: "Recently added movies" and "Recently added series" show each title once.** When a provider adds one title in several versions (4K, FHD, HD, English, Hindi…), the row showed every version. It now shows one card per title. Nothing is merged or hidden: all versions are still in Movies, Series and search.

## 0.26.47

- **TV Live TV: search is at the top of the categories column**, as on Movies and Series. Up from the first category goes to it; Up again opens the top menu. The top-right corner is left to the clock: Back and the guide options (⋮) sit small to its left, so nothing runs under the clock any more (0.26.46 had moved the search row under it).

## 0.26.46

- **TV Live TV: back up to the top of the screen.** The categories, preview and guide sat lower than they should, with an empty band above them (room for the clock was left twice). The top menu now opens in the strip at the very top, above the search row, instead of on top of it.

## 0.26.45

- **TV: text boxes show their highlight over the whole box.** With a long entry (an API key in Settings, for TMDB, Gemini, OpenSubtitles and others), the highlight slid with the text and covered only part of the box.
- **TV Search: the selection stays on the result you're on.** More results keep arriving after a search; each time, the selection was thrown back to the top of Home ("What should I watch?"). It now stays on the same row and tile.
- **TV Search: emptying the search box keeps you in it.** Deleting the whole search rebuilt Home under you and the selection went somewhere else; now only the results go and the box stays selected. Home comes back when you leave the search.

- **Browsing one source's movies or series: a refresh no longer empties the list.** The titles are updated where they are; you keep your place and the selected title.
- **Searching in Movies / Series: the provider's slower answer no longer takes the list back to the first 80 results.** If you had scrolled further you stay there, with the same title selected.
- **Settings: saving or removing a key (TMDB, Gemini, OpenSubtitles…) keeps you on the same Settings page**, at the same place, instead of the first page.
- **TV "What should I watch?": the search box now shows with the words**, so Back clears the results like any other search.
- **Deleting a Live TV recording asks first** ("Delete …? This can't be undone."), like downloads do. Afterwards you're back in the list of recordings.
- **Privacy: your search words stay out of the app log** unless "include titles" is on. A search of a Stalker portal wrote them there.
- **Error messages are in plain words and never show your provider's address.** A failed channel preview, TV guide import, channel change, subtitle or cast now says what happened (no connection, provider took too long, access refused…) instead of raw technical text.
- **One time style everywhere:** with a 12-hour clock, the TV guide, programme info and schedules show "9:30 PM" like the corner clock (they always showed "21:30").
- **PIN boxes (parental PIN, Kids profile) use the app's own style**, with the TV outline, like every other text box.

## 0.26.44

- **Cast to Samsung, LG and other smart TVs (DLNA).** Smart TVs on your Wi-Fi now appear in the same Cast menu as Google Cast devices. The app picks the right way by itself: a TV that takes Google Cast is used as a Cast device; any other smart TV gets the stream through DLNA. Play/pause, seeking and TV volume work from the phone. Provider streams (Xtream, Stalker, M3U with logins or headers) go through the phone, so the TV never needs the login; keep the phone on Wi-Fi while casting. The TV's own player does the playing, so a format the TV doesn't support won't play, and subtitles can't be sent to it.
- **Casting: changing the live channel** now also works for provider streams that need the phone relay.

## 0.26.43

- **TV: the top menu can be reached from every screen.** Live TV on TV never had the menu at all; now Back or Up from the top (e.g. the first category) opens it. On Home and Settings, Up at the top item did nothing once the menu had slid away; it now opens the menu.

## 0.26.42

- **TV: the selection no longer moves on its own after you've moved.** After Right/OK on a category (Movies, Series, Live TV), the app kept trying for a few seconds to move you into the posters or channels, even if you had already gone to Sort, another category or the menu. Opening Live TV or the TV guide grid had the same problem for a moment.
- **TV Movies / Series: old shortcuts removed** that still sent Down from Search/Sort to the posters and Up from the posters to the search box.
- **TV Live TV: a channel search with no matches clears the channel info** above the guide (it kept showing the channel selected before).
- **TV series page: the "TMDB is off" note is plain text** (the remote could never reach it).
- **Settings › Subtitles: the size buttons (Small / Default / Large / XL)** are no longer cut off at the bottom.

## 0.26.41

- **TV Movies / Series: the screen no longer jumps when the menu shows or hides.** The menu used to push the whole screen down (leaving an empty dark strip above the category list) and pull it back up when you moved into the posters. It now floats over the top of the picture; the category list and posters stay where they are.
- **TV Movies / Series: Up and Down on the poster row no longer fall into the category list** (they landed on whichever category was highest or lowest on screen). Down stays on the posters; Up opens the top menu, and Down from the menu comes back to the same poster.
- **TV Movies / Series: Down from Search or Sort stays in the category panel again** (recent searches, then the selected category) instead of jumping to the posters. The app-wide remote rules were handling the key before this screen's own.
- **TV Movies / Series: a search with no results clears the picture and details** of the title selected before, instead of leaving them up with an old "1 / 10+" count.

## 0.26.40

- **Buttons never cut their text.** Buttons given a set height (34–40 dp) had so much padding that their text was clipped top and bottom (e.g. "What should I watch?" on Home). They now keep their size with the text centred and whole.
- **Phone: the "Now playing" bar no longer hides the end of a list.** On Movies/Series, Live TV and a series page, the last posters, channels or episodes could sit under the bar and couldn't be scrolled out from under it. The lists now keep room for the whole bottom menu, bar included.
- **TV Live TV: Left on the categories stays put.** It jumped to the guide-settings button at the far right. Up from the first category now goes to that button above; Down from the last still goes round to the first.

## 0.26.39

- **TV Movies/Series: Down from the search box reaches the recent searches** again (it went straight to the categories). Down from the recent searches then goes to the categories.

## 0.26.38

- **TV Movies/Series: Right from Search or Sort goes to the posters** (from Search, once the cursor is at the end of what you typed).
- **Downloads: Cancel and Pause really stop the download.** A resumed download runs as a new job, but the list could show the old stopped one: it said Resume while downloading, and Cancel/Pause stopped the old job and left the real one running. The list now always shows the live job, and Cancel/Pause stop every job for that title. A download cancelled while paused for playback no longer restarts after you stop watching.
- **Deleting a source is instant.** It leaves the list at once; its channels, titles, guide and search entries are cleared in the background (and finished after a restart if the app was closed meanwhile).
- **"Group 13" in menus and the Kids filter.** Titles saved before their category list carried the stand-in name, which showed in e.g. "Hide category" and hid adult categories from the Kids filter. New titles now get the real name when it's known, and saved ones are corrected in the background.

## 0.26.37

- **TV Movies/Series: Down from Search or Sort goes to the categories.** It used to jump across to the posters. Down now continues down the category column to the selected category (via the recent searches when they show), and Right from a category goes to the posters, as before.

## 0.26.36

- **Categories show their real names, not "Group 6".** When titles or channels arrived before the provider's category list (or a portal sent an empty title field), the category was saved under a stand-in name that was never replaced. The real name is now used as soon as the app knows it, from the provider's category list or any title in that category, and the name is read from whichever field the portal fills.
- **Every poster card in a row is the same size.** A card with a one-line title was shorter than one with two lines, so rows looked uneven. Titles now always take two lines' space (longer ones end in "…"), on Home, Continue watching, Movies/Series on the phone, "More like this" and the cast row.
- **TV Movies/Series: posters no longer slide over the categories.** Scrolled to the right, the posters that had left the row were still drawn over the category panel, and the category list drew over the heading and search box. Lists keep their edges again (the focus outline is drawn inside each item, so nothing needs to spill out), and the category panel always sits above the posters row.
- **TV Movies/Series: Up to Search and Sort keeps the screen still.** Reaching the top of the category panel used to bring the menu down and push the whole screen with it. Now the screen stays put; one more Up opens the menu. The recent-search chips stay inside the panel too.
- **TV App log: more room for the log.** Send, Copy and QR code are one compact row instead of three full-width buttons, and the log box is taller.

## 0.26.35

- **Player: every picture size works.** Fill screen, Stretch and 16:9 relied on the video frame laying itself out again, which didn't always happen (only 4:3, 21:9 and Best fit changed the picture). All six sizes are now worked out the same direct way from the Best fit picture. Note: a 16:9 film on a 16:9 TV fills the screen already, so Fill, Stretch and 16:9 look the same as Best fit for it; they differ on wider films (e.g. 2.39:1) and older 4:3 channels.
- **TV: the App log no longer spills over its buttons.** Turning off clipping so focus outlines aren't cut also let the scrolled-away part of the log draw over the whole window. Scrolling lists (and the log's wide text) now always keep their edges, on every screen, and the log sits in its own box under the buttons.

## 0.26.34

- **TV movie and series pages: Left at the start of a row stays in the row.** Left on the first cast member or the first "More like this" poster jumped up to the Back button at the top of the page. Left/Right never leave their row, but that check skipped anything scrolled off screen, and the Back button was. Now an item in another row can't be reached sideways, on screen or not, on every screen.
- **TV Settings › Sources: the selection stays where you were.** Delete, Refresh, Edit, the switch or any other source action rebuilt the list after its dialog closed, and the selection jumped up to the top. It now returns to the same button on the same source (or the next source after a delete). The same now holds everywhere a screen rebuilds after an action or a dialog: Home (e.g. Clear all, remove from a row), Live TV categories, Downloads, Hidden titles, Security and Data usage.
- **Player panels: choosing an option no longer jumps the selection.** Options that update their own panel (toggles, sizes, speeds, tracks…) redrew it with the selection back on the first or ticked option; it now stays on the option you pressed.
- **TV Movies/Series: the search box no longer covers the title.** Search and Sort sat in the top-right corner and, with the menu and clock above them, ended up over the selected title. They now live at the top of the category panel (Sort beside the heading, the search box under it), leaving the right side to the title, its picture and the clock.
- **TV: 4K films no longer show only a green screen.** The TV player drew video through a TextureView, which many TV chips can't use for 4K / HDR (10-bit) video, leaving a green picture. On TV the player now uses a SurfaceView, which passes the picture straight to the TV's video hardware (as TV players normally do). The phone keeps its current surface.

## 0.26.33

- **Live TV: no more replaying the same clip, and less buffering.** Live channels went through the same stream cache as films. A channel's address never changes, so after a reconnect the cache handed back the minutes it had stored earlier instead of the live picture, and the clip repeated. On top of that, live TS streams were treated as seekable, so a reconnect asked the server for an old position, which IPTV servers answer by replaying their buffer. Live TV now always reads straight from the provider and reconnects to the live point, for Stalker, Xtream and M3U alike. Films and episodes keep their cache.

## 0.26.32

- **TV: the outline round a selected poster is never cut off.** A selected poster used to grow slightly, and the part that grew past its row was cut off at the top and bottom of the outline. Posters no longer grow; the white outline (slightly thicker) is drawn inside the poster's own edges, so no row, list or screen edge can cut it. Also a little lighter on the TV: nothing animates on selection.

## 0.26.31

- **TV Home: Up from the top goes into the menu.** With the menu showing above, Up on "What should I watch?" (or the top item of any screen) stopped there; it now goes into the menu.
- **TV: selected posters really aren't clipped now.** Rows were told to let a selected poster draw past their edge, but weren't redrawn, so the old cut-off stayed until something else repainted them. They redraw at once now (Movies, Series and everywhere else).
- **TV Settings: roomier, and the outline no longer covers the rows.** Rows are taller with more space at the sides and between them, the pages keep further from the screen edges, and the selection outline follows the row's tile instead of spilling over its neighbours and the icon at its edge.

## 0.26.30

- **TV: the top menu is shown when you arrive, so you always know where it is.** On Home, Movies, Series and Settings the menu sits at the top when the screen opens (the screen below it moves down to make room). Moving Down into the rows slides it away to give the content the full screen; coming back Up to the top slides it back, and Up again (or Back from anywhere) goes into it. Live TV keeps the whole screen for the channels: there the menu appears on Back, as before. This follows how Google TV, Prime Video and Apple TV handle their top menus.
- **TV, first start: a short tip** under the menu ("Press Back anytime for the menu") shows once and fades after a few seconds.

## 0.26.29

- **TV: moving Up in a list keeps the selection in the middle.** In the Movies/Series category lists (and the other centred lists), pressing Up used to let the selection creep towards the top; the list now re-centres after its own scrolling, so Up behaves like Down.
- **TV Home tidied.** The "AUREA · IPTV / Discover" heading is gone on TV (the spotlight already shows where you are); "What should I watch?" is a small pill at the start of the row.
- **TV Home: the spotlight no longer disappears.** After a search, the spotlight stayed hidden and the rows slid up under the clock. Back while searching now clears the search (a second Back closes it), and the spotlight returns as soon as you're browsing again.

## 0.26.28

- **Player: changing the clock or time options stays on the same row.** In Player options › Clock & time on screen, OK now changes that row's value in place (shown in gold) and the selection stays there, instead of the list rebuilding and jumping back to the first option. Changing several options no longer stacks copies of the panel behind Back.
- **TV: the outline around a selected poster is no longer cut off.** The selected poster (or thumbnail) grows slightly; its row used to clip it at the top, bottom and ends. Rows now let it show in full, everywhere posters, thumbnails and buttons are selected (Home, Movies, Series, title pages, episode rows, search). Home rows also have a little room at their ends, and Recently played's Clear all button sits inside the edge.
- **TV: no more black edges.** The Movies, Series and Live TV screens still had a pure black background and black fades at their left and bottom edges, which looked like black bars beside the app's own dark blue-grey. They now use the app's background colour, and the category panes use the shared panel colour. Videos keep their black background.
- **TV Home: search opens from the menu.** The Home search box is no longer shown all the time on TV; the magnifying glass in the top menu slides it in at the top of the screen (the spotlight steps aside) and opens the keyboard, so results show above and beside the keyboard. Leaving the box empty hides it again and brings the spotlight back.
- **TV: the clock sits on the picture.** On Home and the Movies and Series screens, the picture now runs all the way to the top and the clock floats over it in the corner, instead of sitting in a plain band above the picture. Search and Sort on the Movies/Series screens move down below the clock so nothing overlaps.
- **TV: no dark area beside the keyboard.** The screen used to shrink to the space above the keyboard, leaving an empty dark strip on both sides of it. Now the screen stays full size behind the keyboard (like other TV apps) and only slides up when the field being typed into would otherwise be covered.

## 0.26.27

- **TV: the selection stays in the middle of the lists.** In the Movies and Series category lists, the Live TV category list and the player's option panels, the selected row now stays in the middle and the list moves under it (the Live channel list already did). Going back from the posters (or channels) to the categories no longer makes the list jump: the category returns to the same middle spot it had while browsing. Near the top and bottom of a list the selection moves to the edge, since the list can't move further.

## 0.26.26

- **TV: the clock has its own space.** Every TV screen now keeps a slim strip along the top for the clock, so nothing on any screen can sit under it. This replaces 0.26.25's check that moved a screen down after it opened: no checking, no shifting, every screen lines up the same way. On Live TV the strip goes away while a channel fills the screen.

## 0.26.25

- **TV: the time in the corner.** Every screen except the players shows the current time in the top-right corner (it follows the TV's 12 / 24-hour setting). On Live TV it hides while a channel fills the screen. If anything on a screen would sit under it, that screen moves down just enough to clear it.
- **Player: clock and playing time on the picture (optional).** In Settings › Playback › Clock & time on the picture, or in the player under Player options › Clock & time on screen:
  - Clock: Off, Small, Medium or Large, in the corner you choose (top right by default).
  - Playing time: elapsed / total (01:14:15 / 02:25:46), time left (−01:11:31) or when it ends (Ends at 10:42 PM); Small, Medium or Large; in the corner you choose (bottom right by default). Put both in the same corner and they stack.
  - The playing time hides while the controls are up (they show the timeline). On TV a clock in a top corner stays up with the controls; on the phone, and in a bottom corner, it steps aside for the buttons.
  - Both players, phone and TV. No playing time for live channels. Off by default; it uses the player's existing once-a-second update, so it adds no work.

## 0.26.24

- Not released (replaced by 0.26.25).

## 0.26.23

- **New look everywhere, including pop-ups.** The player's option panels (subtitles, audio, speed, quality, more), dropdowns, choice lists, the Live TV channel panel and a few screens still used colours from the old blue look; they now use the same dark panels and gold highlights as the rest of the app. Dialog boxes and pop-up menus follow the same style. Colours only: no extra processing.

## 0.26.22

- **Phone player: Full screen works like YouTube.** In portrait, the Full screen button now turns the picture to landscape, and Exit full screen turns it back to the normal portrait player (video on top, details below). Before, it stretched the player over the tall screen, so a wide film showed as a small strip, and coming back could leave a different-looking portrait player. Auto-rotate takes over again as soon as you turn the phone the same way. With rotation locked it switches in place, as before. Same in the backup (VLC) player.
- Coming back to portrait, the video box takes its size from the screen as it is now, so it matches the size it had before full screen.

## 0.26.21

- **TV: menu at the top.** The side menu is replaced by a pill menu across the top: Home · Live · Movies · Series · Search · Settings. Press Up from the top of any screen (or Back on a main screen) to reach it, Left / Right to move along it, OK to open, Down to go back to where you were. It floats over the screen, so nothing moves or reloads when it opens.
- **TV: Search in the menu.** The magnifying glass opens the search box (movies, series and channels) with the keyboard ready.
- **Keyboard no longer covers the screen.** Text boxes ask for the normal keyboard, not the full-width typing bar that hid everything behind it.
- **Recording from the guide works with more channels.** Channels sent as HLS playlists (.m3u8, common on M3U and some Xtream lines) now record properly: the app follows the playlist and saves the video in the best quality offered (before, these saved a useless text file). Programmes set to record show a red dot in the guide; cancelling from the guide also stops a recording already running for that programme. Encrypted streams can't be recorded and say so in the App log.

## 0.26.20

- **New look, phone and TV (first step).** A warm gold accent, rounded pill buttons, settings shown as rounded tiles with an icon box, darker panels and a clear white outline around the selected item on TV. Player: a gold Play / Pause button and round see-through option buttons on TV, with a larger title. Only colours and shapes changed: no extra pictures, blur or animation, so it is no slower on low-power TVs, and the remote moves exactly as before.

## 0.26.19

- **Send sources from phone to TV.** On the TV: Settings → Receive from phone (or "From your phone" when adding the first source) shows a QR code. On the phone: Settings → Send sources to TV, pick the sources and scan it. Logins are encrypted with a one-time code and only go over your home Wi-Fi, never the internet. No camera? Type the address and code the TV shows. Works for Stalker, Xtream and M3U links (a playlist file saved on the phone can't be sent).
- **Continue watching on the TV home screen (TV app).** Unfinished movies and episodes appear in the TV home screen's Continue watching / Play next row and resume where they stopped. Titles that are hidden or locked, and anything from sources that are switched off, stay off the home screen. It depends on the TV's launcher showing other apps' titles.
- TV test: a pretend Stalker portal with a 1,330-episode series and slow pages, added through "Receive from phone", so series and transfer problems show up before a release.

## 0.26.18

- Android Auto removed completely. Its leftover code (the channel list a car screen could browse, and starting a channel from the car) is gone. The playback notification, lock screen, Bluetooth and headset buttons work as before, including next / previous channel on live TV.

## 0.26.17

- TV App log: opens on "Send to developer"; the log is a box of its own, and Up from it goes straight to the options above instead of scrolling line by line to the top. The "Titles in log" switch can be selected with the remote.

## 0.26.16

- App log: "Show as QR code". Scan it with a phone's camera to get the report as text (app and device, the last crash in full, the newest log lines), then send it by WhatsApp, email or anything else. It is cleaned like the GitHub upload: no passwords, tokens, MAC or server addresses. Handy on TVs, and for friends and family who don't use GitHub.
- TV: the side menu appears only when it is selected: with Left at a screen's left edge (for example from the category list), or Back on a main screen. Screens and settings pages open without it, and it hides again when you move back into the screen.

## 0.26.15

- App log: the last crash is shown in full at the top (wrapped, readable on a TV), so it can be reported.
- TV test: opens a series page and moves along its episode row, checking the page stays open.

## 0.26.14

- Stalker, long seasons (1000+ episodes): every episode slot appears at once from the provider's count, and episode titles and pictures are fetched for the part of the row you're looking at (plus the start and the end), not all 90+ pages in the background. Pressing Play fetches only that episode's link.
- Player episode list (Stalker): the episodes already saved appear at once; the full season is fetched behind them.

## 0.26.13

- Series page: moving along the episodes no longer loses your place when more episodes (or TMDB names) arrive; the row is updated in place instead of rebuilt.
- Xtream / M3U series: the episodes saved last time appear at once; the provider's list follows and only redraws the row if something changed.
- Stalker series: long seasons load about twice as fast. Each episode page used to download page 1 again to check the portal; page 1 is now remembered. (Play links were and still are fetched only when you press Play.)
- TMDB episode names wait until the episode pages settle, so they don't slow the loading down.
- TV Movies / Series lists: Up from the posters goes to the search box, Down from the search box (or Sort) goes back to the posters, and closing the keyboard with Back selects the first result.
- TV: the black strip left of the side menu is gone (the edge gap is now part of the menu).

## 0.26.12

- Player episode list opens much faster, especially for daily shows with 1000+ episodes: the saved list is shown at once (the provider's newest list is fetched behind it and used next time), the list is kept in memory while you watch, Watched marks are read once instead of once per episode, and long seasons are shown 100 episodes at a time, opening on the block with the playing episode ("Choose episodes" picks another block). The Down episode row in the player holds the episodes around the playing one.
- TV series page: the episode row wraps round. Left on the first episode goes to the last, Right on the last goes to the first.

## 0.26.11

- Home stays still: the TMDB rows (Trending, New releases, Top rated) take TMDB's newest order once a day. In between, posters never swap places; newly found titles are only added at the end of a row, and rows you're looking at aren't redrawn (changes appear the next time Home is drawn).
- Series: when a provider only says "Episode 1", the episode's name and summary come from TMDB (and its picture, if the provider has none). Episodes load as before and TMDB fills in afterwards, in the background; space for the lines is kept so nothing moves, and nothing is shown if TMDB has no answer. Works with season/episode numbers, and with one long list numbered straight through (Episode 45 → Season 5, Episode 5) when the provider's episode count matches TMDB's. On TV, the selected episode's summary is shown under the row.
- TV: App log no longer traps the remote in the log text; "Start with the TV" opens as a side panel.

## 0.26.10

TV:
- Series pages are one column like the movie page: title and buttons, then the season and its episodes as a sideways row of large pictures (Left / Right moves along, OK plays, hold OK for more), then cast and "More like this".
- Movies and series lists load the next rows' posters while you're still on the current ones.
- Home holds a grey placeholder where a row is still loading (picks for you, recently added, TMDB rows), so the rows below don't jump when it arrives.

## 0.26.9

TV look and feel:
- Menus, pickers and forms open as a full-height panel on the right instead of a small box in the middle. Short yes/no questions stay as centred boxes.
- One focus style everywhere: a brighter fill with a clear light outline that follows the item's shape; posters get a white ring and grow slightly (3%). The focus motion is a short 160 ms everywhere.
- Movie and series pages share one layout: the backdrop fills the screen, the title sits low on the first screen with a two-line summary, one large Play / Resume, and the other actions as small round icons named under the row when selected. Episode pictures are larger.
- Home: Continue watching comes first, then your own rows (new episodes, Watch later, picks for you), then what's new. The top area shows whatever is selected, Continue watching included, across the full width. Voice and Downloads buttons are gone from the top (use the remote's mic; Downloads is in Settings).
- Section headings are plain white words at a readable size; the accent colour is kept for the selection and main buttons. A bit more space around Home.

## 0.26.8

- Followed and watched series: only episodes after the latest one already known count as new. When a provider adds older seasons or episodes later, they're added quietly: no "new episodes" notice, no automatic download, nothing on Home.

## 0.26.7

- Settings › App log › Send to developer (GitHub): sends the newest part of the log, with an optional note, as an issue in your own private GitHub repository. Set the repository and a token (limited to that repository's issues) once per device; they're stored encrypted on the device. Before sending, passwords, tokens and MAC addresses are removed, providers appear by their source name, and other server addresses and IPs are hidden.

## 0.26.6

- Live TV guide (TV): Right on a channel goes into its programmes again; a later programme's details offer Remind me.
- Full-screen Live: the channel list opens on the left, with a see-through schedule beside it (past, now and later). Right goes into the schedule, Up/Down moves through any programme, Left comes back. OK plays the programme on now, plays a past one from the provider's catch-up archive, or sets a reminder for a later one; hold OK for record, start over, catch-up and reminders.
- Full-screen Live on TV: Left (with the controls hidden) opens the channel list; with the controls showing, a Channels button sits next to the others. Series get an Episodes button.
- Series in the TV player: Down from the buttons shows the season's episodes as a row of pictures.
- Search history under the search box: Clear all comes first, and each term's × can be reached with the remote.
- Smart search understands nicknames (SRK, Big B, Akki…) and, when a year has no films yet ("shahrukh khan movies 2025"), shows the latest instead of nothing.
- Removed automatic backup channels: a channel that fails no longer jumps to another channel.

## 0.26.5

- Picture size: 16:9, 4:3 and 21:9 now resize the picture to the screen in that shape instead of shrinking it into a small box. In the fallback player, Fill screen and Stretch were swapped; fixed.
- TV: phone-only options are gone: Lock screen and Screenshot in the player menu, fingerprint unlock, Download on Wi-Fi only, and the rotate-your-phone hint.
- Wording works for remote and touch ("Select" instead of "Tap", "this device" instead of "this phone").
- Choosing a file (playlist, subtitle, backup) on a TV without a file browser now explains why instead of failing.

## 0.26.4

- Series page on TV and landscape: the cast and "More like this" rows no longer run under the episode list.

## 0.26.3

- TV: on Home, Right at the end of a row stays on the last title instead of jumping to the buttons at the top, and Right from a top button no longer drops into a row.

## 0.26.2

- TV: fixed Movies and Series closing as soon as they opened.
- TV: Back works step by step again: from posters or channels to their category, then the menu, then out. On a title, a settings page or Add source, Back simply goes back.
- TV: pages open on their first option instead of the Back arrow.
- Fixed a rare crash when changing category while a Stalker page was still loading.

## 0.26.1

- Series pages have a Play button that picks up where you are: Resume the episode you were watching, Next once it's finished, or Play from the first episode.
- TV: channel logos in the Live TV list.
- TV: screens open on their content, not on the side menu.
- TV: Home no longer shows an empty black band when there is nothing to feature.
- Downloads list is read once and reused, so Home and Settings open faster.

## 0.26.0

- Speed: the published APKs are now optimised release builds (earlier ones were debug builds, which Android runs with its optimisations switched off). Same signing key, so it installs over the previous version. Ready-made performance profiles for the libraries are installed on first launch.
- Home reads everything it shows (history, favourites, watch later, downloads, new episodes) on a background thread and only draws on screen, so opening Home and coming back to it no longer stutters.
- TV: Google Cast is no longer started on the TV (no network device discovery each time a player opens), the Cast button on title pages is gone, and phone-only settings (mobile data, charging, picture-in-picture) are hidden.
- Lists: no change animations on the channel list, spare rows kept ready, and the TV poster row prepares the next posters in advance.
- Live: the total channel count is read off the main thread.
- Removed unused code and resources.

## 0.25.4

- TV focus overhaul. Pressing or holding the remote now moves strictly through the list you are in: the next item is always the next one, even when it hasn't been drawn yet, so the selection no longer flies to the sort button, the search box or another pane. A held button stops at the end of a list; a fresh press there moves on as usual.
- When a list or pane refreshes under the remote (new titles arriving, categories updating, Home redrawing after you come back), the selection stays on the same row and the pane keeps its scroll, instead of jumping to the top of the screen.
- Movies and Series: the category list no longer rebuilds while titles load, so it stays where you are; Back or Left from the titles returns to the current category; background refreshes wait while you're browsing titles.
- Live: the category pane keeps its place when it updates; the channel list hands the remote to the current category while it reloads.

## 0.25.3

- TV: the menu moved to the left edge. Left from the first item of a row (or Back) opens it on the current tab; Right returns to where you were. It still hides while you scroll through lists.

## 0.25.2

- Full-screen Live: the channel list now has a category drop-down at the top, and the channel the remote rests on shows its programme details (now, time left, description, next) in a second box beside the list. Zapping follows the category you pick.
- Movies and Series: no more stretched or wrong posters flashing while scrolling through categories. Recycled cards are cleared before the new poster loads, and on TV posters appear without a crossfade (smoother on low-power boxes).

## 0.25.1

- TV: **OK or Right on a category goes straight into its content** (channels in Live TV, titles in Movies/Series), as soon as they're loaded. The selection no longer jumps to the top of the category list.

## 0.25.0

- TV launcher shows the **new green Aurea banner** (the old blue one was still used on TV).
- **TV guide:**
  - Right goes into a channel's programmes, and Left/Right steps through them. The hours move along up to a day ahead.
  - The details above show the selected programme. OK on a later programme shows its details, with a button to watch the channel now. Back returns to the channel names.
  - Xtream channels now fill in their programmes straight from the provider, a few rows at a time, with no guide address needed.
- TV **movie page:**
  - The backdrop fills the screen behind a larger title, details and description.
  - Buttons are pills in one row, with Play / Resume filled.
- TV **series page:**
  - The backdrop sits behind the page, the title is larger and there is no extra top bar.
  - Watch later, Watched, Follow and Download are one row of pills.
- TV **Home:** a spotlight at the top shows the selected title's backdrop, year, length, rating, genres and story as you move along the rows.
- TV Movies/Series: changing category shows the new category's first title (details and backdrop) straight away.
- TV menu: stays hidden while you browse. Back brings it back and puts the selection on it, and Back from the category list goes to the menu.

## 0.24.7

- TV: **recent search chips are selected whole.** The selection used to show as a blob on the word. OK searches again; hold OK removes the chip.
- TV: the focus highlight follows the round ends of chips and short buttons.
- Faster lists: saved TMDB details (artwork, titles) are kept in memory for a few minutes, instead of being read and parsed again for every poster.

## 0.24.6

- TV: **Movies and Series laid out like TiviMate.**
  - Categories run down the left. Resting on one shows its titles straight away; locked ones wait for OK.
  - The selected title's details sit at the top over its backdrop: year, length, rating, genres, cast and story.
  - One row of posters runs along the bottom, with a "12 / 80" counter.
  - Back steps from the posters to the categories, then leaves.
- Stalker: a category shows the titles already saved straight away, then adds more from the portal (it used to wait for the portal first).
- Library posters bind faster: source names are no longer read from the database for every poster.

## 0.24.5

- TV: **TiviMate-style focus.** The selected item is shown with a lighter filled background instead of a coloured border, on every screen and in dialogs. Posters get a light wash and an accent bar under them, so the picture stays clear.

## 0.24.4

- TV: **Watch trailer plays smoothly.** On TV the trailer opens in the YouTube app (or SmartTube), which plays it natively. A web page player stutters on TV boxes. Without a YouTube app, the in-app player is used, now with hardware drawing.

## 0.24.3

- TV menu:
  - It now sits inside the TV's safe area, so the TV no longer crops its right edge. Icons and labels are centred.
  - It **hides while you move up or down through rows, lists and categories**, so results get the full width.
  - Back, or Right at the screen's right edge, brings it back. Moving to the top of a screen shows it again.

## 0.24.2

- **Faster start, smoother first minute.** Home was drawn twice when the app opened, then redrawn whole each time a row finished loading (Recently added, TMDB rows, You may like). The remote's focus jumped and moving around lagged until it all settled. Now Home is drawn once and late rows slot in without rebuilding the screen. Saved TMDB rows are read off the main thread, and background jobs are scheduled off it too.
- **Show button for API keys** (TMDB, OpenSubtitles, Gemini) in Settings and in the player's OpenSubtitles key panel, on phone and TV.

## 0.24.1

- TV app: the Live TV / guide screen is laid out like TiviMate:
  - Categories run the full height on the left.
  - The preview window sits at the top, with the selected programme's details beside it.
  - Today's date and time head the guide, above the half-hour marks.
  - A line across the rows shows the current time.

## 0.24.0

- TV app: **Live TV and the TV guide are one screen** (like TiviMate):
  - Every channel row shows its programmes for the next three hours, with times across the top.
  - Up top: the selected channel's programme (title, time, how long is left, description, what's next) beside the preview window.
  - Categories stay on the left. OK plays the channel in the preview, OK again goes full screen.

## 0.23.7

- **Subtitles stay on.** The subtitle you choose for a movie or an episode is remembered: leaving the player and coming back, or resuming the title later, keeps it (or keeps it off).
- TV app: **in-app updates reopen Aurea** when they finish installing. The first time, Aurea asks once to allow "Display over other apps", which Android needs for this. A message now says the update is installing.

## 0.23.6

- TV player: **Left / Right in full screen only seek.** The controls no longer pop up while seeking (a seek's short buffering used to bring them up, and the next presses then moved between the buttons).

## 0.23.5

- Live TV:
  - **Back from full screen keeps the channel you changed to.** If you went through channels with Up / Down in full screen, the preview now carries on with the channel you were on, without reloading it.
  - TV: the category list and the channel list go round. Up on the first goes to the last, Down on the last goes to the first. Left on a category goes to the buttons at the top.
- Home: the Settings button at the top is gone (Settings is in the menu).

## 0.23.4

- **Search no longer freezes or crashes on TV.** Discover, Movies, Series and Live TV search is much faster: one letter finds names starting with it, the provider is asked from two letters, and result rows show 24 at a time with a "More" tile.
- TV player:
  - Hold Left / Right (or ⏪ ⏩) to seek faster; the jump happens when you let go.
  - Left / Right on the progress bar seek.
- Live TV:
  - **Channel numbers** in front of channel names: 1, 2, 3 … from the top of the list you are looking at. Number keys, the TV guide, the player's channel list and the channel banner use the same numbers.
  - TV: channel names use the whole row instead of wrapping onto two lines; the TV guide's channel column is wider.
  - Pressing OK twice opens full screen once and stays there.
  - Back from full screen returns to the channel you were watching there, not the one you first opened.
  - Player: **Channel list** button instead of Subtitles; it lists this category's channels with numbers. Subtitle options are hidden for Live TV.

## 0.23.2

- TV app:
  - **Live TV full screen stays full screen.** It no longer drops back to the preview.
  - Full-screen remote, without bringing up the player controls: Left / Right and ⏪ ⏩ skip 10 seconds with a slim time bar; Next / Previous go to the next or previous episode (or channel); Channel up / down, Up / Down and number keys change channel; Play / Pause shows a small Paused bar.
  - The player opens with Play / Pause selected, never Back.
  - Back goes one step at a time: a player menu opened from another menu returns to it, then the controls close, then the player. Settings pages go back to the settings list.
  - Text boxes don't open the keyboard just by being selected: press OK to type. Up / Down / Left / Right move in and out of them.
  - Recent searches under the search box can be reached with Down.
  - Episodes: the row is the one stop. Hold OK for Download and Open in another app (and watched marks).
  - The selection outline no longer gets cut off on poster rows.
- Phone and TV: Discover search results are shown as one row each of Movies, Series and Live TV.

## 0.23.1

- **Phone: fixed the update being blocked by Google Play Protect.** The phone app no longer contains the TV app's installer and start-up code, which it never used.
- TV app:
  - Full screen on Live TV now stays full screen. It no longer drops back to the preview and pauses.
  - Right from the category list goes straight into the channels.
  - Down from a text box (e.g. the Stalker MAC) goes to the button below, not the side menu. Left / Right at the end of the text leave the search box (e.g. to Sort).
  - Movies and Series open on the first title, not the search box.
  - Player panels (Subtitles, Audio, Picture size, More options) open with an option selected, not the whole box.
  - The selection outline is no longer cut off at the sides.
  - Title pages have proper TV margins and open with Play selected. The TMDB hint is no longer cut off.

## 0.23.0

- **New: Aurea for Android TV.** A separate TV app (Android TV, Google TV, Fire TV) that shows on the TV's home screen. It installs alongside the phone app and uses the same sources and features (Stalker, Xtream, M3U, TMDB, OpenSubtitles).
  - Made for the remote: Up, Down, Left and Right go where you'd expect on every screen. The side menu is on the right.
  - Live TV like TiviMate: categories on the left (with **Favourites** and Recently played), channels in the middle, and a preview window with Now / Next on the right.
  - Press OK on a channel to watch it in the preview. Press OK again, or leave it for 5 seconds, and it goes full screen.
  - Change channel by typing its number on the remote. Channel up / down, Last channel and Guide buttons work too.
  - A channel banner (number, name, Now / Next) shows briefly after each channel change.
  - Player controls sit in a slim bar at the bottom, so they don't cover the picture. Play / pause, stop, fast forward, rewind, next and previous work from the remote.
  - TV guide with a preview window of the channel you're watching.
  - Add a favourite by holding OK on a channel or title.
  - Stalker: the MAC address is filled in for you, and you can change it.
  - Updates install from inside the app (Settings → Check for updates). It is also available at a fixed download link for the Downloader app.
  - Lighter on low-powered TVs: smaller image cache and no fades.
- Phone app: no visible changes in this version.

## 0.22.1

- Fixed: the **‹ ›** channel buttons on the Live TV preview showed as empty dark circles. The arrows are visible again.
- Fixed: the category menu (Movies, Series, Live) was see-through, so posters and the bottom bar showed through it. It is now solid.
- Series player held upright: the round play / pause button was cut off at the top and bottom. The middle buttons are now a little smaller there and fit.
- Same arrow-style back button on every screen (Live TV, TV guide, Library and Connections used a small "‹" text button).
- Live TV header: the guide and ⋮ buttons now match.
- Settings: Profiles, App log and Check for updates have their own icons instead of the same "i" icon. The TMDB switch now sits in a card like every other switch.
- The TMDB hint on movie and series pages pointed to "Settings → Library & artwork", which does not exist. It now names **Movie info (TMDB)**.
- Play (▶) and other symbols always draw as plain white icons, never as coloured emoji on some phones.
- "1 sources" now reads "1 source".
- Smoother Home: the source list and favourites are read once per screen instead of once per poster, and Home search runs in the background.
- The app log is written in the background instead of on the screen thread.

## 0.22.0

- Series: **previous episode** and **next episode** buttons either side of the 10-second buttons, in both players. Previous goes back across seasons too. A picked episode resumes where you left it.
- Series: an **Episodes** button in the player (and in Player options) lists the season's episodes, with watched ones marked and **Change season** to switch seasons. Works for Stalker, Xtream and M3U.
- Live TV preview: **‹ ›** buttons on the preview step through the channel list below it.
- Live TV player: the guide's **Now / Next** programme is shown under the channel name and refreshes every minute.
- Live TV player: **Go to channel number** in Player options. It uses your own channel numbers first, otherwise the channel's position in the current category.
- Casting remote: previous / next episode (or channel) buttons.
- Headset and remote Previous / Next keys now change episode for series.
- Home opens faster on large catalogues: "Recently added" is loaded in the background and kept until the catalogue changes, instead of sorting every title each time Home is drawn.

## 0.21.4

- Fixed: auto-play next episode changed the title but kept playing the previous episode (the VLC player reloaded the old episode's link, for example when a subtitle was switched on).
- Subtitles from the provider now come first. Automatic download waits until the stream's own subtitles are known, and only downloads from OpenSubtitles when there are none. If provider subtitles appear while a download is running, the download is discarded and the provider's track is used.
- OpenSubtitles search for episodes is prefilled with the series name plus separate **Season** and **Episode** fields, and uses them. Automatic downloads for episodes search the same way.
- Recently played shows a series once, not every episode. Continue watching keeps only the latest episode of each series. Removing a series from Recently played removes its episodes too.

## 0.21.3

- New casting remote. It fits the portrait preview as well as full screen, so nothing is cut off:
  - top row: the TV's name, plus **Subtitles** and **Sync** buttons that are always visible for movies and episodes
  - large rewind 10 s / play-pause / forward 10 s buttons and a seek bar
  - proper TV volume buttons with a level bar, and **Stop casting**
- Casting from a movie's details page now opens the player with this remote, so you can choose subtitles, sync and control playback there.
- The VLC player's casting remote also has Subtitles and Sync: downloaded or phone subtitles go to the TV, the same as in the main player.

## 0.21.2

- Player: leaving full screen returns to the same portrait preview (16:9 video on top, details below) instead of a tall, backdrop-sized video. The layout used the old landscape width right after rotating; it now uses the new width and re-checks once the screen has finished rotating. Applies to both the main and the VLC player.

## 0.21.1

- Casting keeps going with the phone screen off. When the phone sends the video to the TV, the app asks once to run without battery restrictions, because Android's battery saver otherwise cuts the app's network soon after the screen turns off and the TV pauses. Tap **Allow** (you can also choose **Don't ask again**).
- The cast relay also holds the Wi-Fi lock that newer Android versions respect.
- App log: screen off/on while casting is recorded, with the battery and lock state, to help if the TV still pauses.

## 0.21.0

- Subtitles while casting: a downloaded or imported subtitle that's on when you start casting now shows on the TV, styled with your subtitle size and colours. It also follows to the next episode.
- The casting remote has new **CC Subtitles** and **⏱ Sync** buttons. Search and download subtitles (OpenSubtitles), pick a file from the phone, turn subtitles off, or fix their timing while the TV plays.
- Changing the subtitle or its timing on the TV briefly reloads the video at the same spot (Chromecast can't swap subtitles in place). Timing changes are sent once you stop tapping.

## 0.20.3

- Casting: MKV movies and episodes are sent to the TV as a playable video instead of "video/x-matroska", which the Chromecast player refused.
- Casting: if the TV starts and then can't play a video (for example AC3/DTS audio it can't decode), the app now says so instead of failing silently.
- Fixed a crash when leaving the Sources screen while a refresh was finishing.
- Stalker: modules the portal doesn't have are no longer probed with extra requests.

## 0.20.2

- Stalker: movie and series totals come from the portal's real "All" list (category `*`) as well as category 0, keeping the larger number. Some portals answer category 0 with only a few titles, which made the counts far too small.
- Stalker: a refresh no longer clears the saved totals first, so a failed refresh can't leave a source with tiny or missing counts. The totals are still fetched when the category list fails.
- App log: each refresh records what the portal reported for each module (or why it failed), to help with any remaining count problems.

## 0.20.1

- Stalker: movie and series counts show within seconds again. The "All" total request now falls back to the same query formats browsing uses, so portals that answer the first format with 0 still report totals. The three modules are asked at the same time.
- Stalker: adding or refreshing a source no longer waits behind a background category check that is still running, and a check stuck waiting to retry is restarted.
- When a portal only gives one VOD total, the source line shows it ("N movies & series") instead of "counting…". The line updates by itself while the counts are still arriving.

## 0.20.0

**Mark as watched**
- Movies and series can be marked as watched (or not watched): long-press any poster, the new ✓ button next to ♥
  on a movie, or "Mark as watched" on a series. Marked titles get a ✓, leave Continue watching (movies) and are never
  recommended to you again.
- Recommendations learn from them: "Because you watched…" and "Top picks for you" now use what you marked as watched
  as well as what you played, so they improve even for titles you watched elsewhere.

**New seasons and episodes of series you watched**
- A series you mark as watched is followed automatically. When the provider adds episodes, Home shows it in
  **New episodes for you**, with "Season 3 is here" or "2 new episodes" on the poster, and you get a notification.
  It leaves the row once you open the series.
- Checked every 12 hours and also shortly after you open the app (at most every 6 hours). Followed series work the same way.
- Marking a series as not watched stops the automatic follow (a follow you set yourself stays).

## 0.19.3

- Live TV: coming back from the full-screen player no longer leaves the preview picture pushed down with an empty
  strip at the top. The preview now draws inside the screen layout, so it always fills its card (rounded corners
  included) after the player rotates to landscape and back.
- Clean-up for the phone-only app: removed about 70 unused classes and functions, the leftover remote/D-pad code
  in the TV guide and on Home, and old TV-era settings. No visible change; a smaller, simpler codebase.
- Repository tidy-up: one CHANGELOG.md instead of 56 files; old design/history documents, Windows build scripts and
  about 260 obsolete test scripts removed. The emulator phone test and the JUnit tests remain.

## 0.19.2

Crash fix found by the automated phone stress test.

- Fixed an app crash ("did not call startForeground") when leaving the player or switching channels just as
  background playback was starting. The background-playback service now always meets Android's foreground rule
  and closes itself cleanly if playback has already stopped.
- Android 12+: background playback can no longer crash the app if Android refuses to start it from the background.

## 0.19.1

- Bottom bar behaves like a standard phone app: each tab opens directly above Home, so Back from any tab goes to Home.
  Fast tab switching no longer piles up screens (less memory, no long Back chains).
- A double tap on a tab opens one screen, not two; tapping the tab you are already on does nothing.
  From a sub-screen (title details, a category, a settings page) the highlighted tab still takes you to that tab's main page.
- Phone robustness test: now adds the sample playlist correctly, uses phone-only input (no trackball) and records the
  frozen thread when an "app not responding" happens.

## 0.19.0

Phone-only release.

- Android TV support removed: the TV launcher entry, TV banner, TV-only screens (about 9,000 lines of code),
  D-pad focus handling, TV side menu and auto-start-on-boot are gone. The app is now built for Android phones only.
- Fewer permissions: no longer asks for boot-completed, draw-over-other-apps or special foreground service.
- Phone players: tap/swipe gestures (brightness, volume, seek) always on; headset and media buttons still work.
- Background play and Picture-in-Picture available on all phones.
- Phone tile sizes restored for posters, rails and Continue Watching.
- Kept from 0.18: smart search in Movies and Series, and Back from a title returns to your Home search results.
- New automated phone robustness test (journeys + random-input stress test on an emulator) to catch crashes and freezes.

Installs over the previous version; your sources, favourites and history are kept.

## 0.18.0

- **Side menu on TV.** The bottom menu bar is replaced on TV by a slim menu on the right edge (Home, Live, Movies, Series, Settings). Press Right from the last item in any row to reach it; press Left to go back to where you were. Live TV keeps its full-screen picture; Back takes you Home.
- **Smaller posters on TV.** About seven posters across in Movies and Series, and smaller tiles on Home, so more fits on screen.
- **Selection outline no longer cut off at the edges.** Lists get a little room so the enlarged, outlined poster is fully visible.
- **Left/Right between panes.** On screens with two columns (for example a series: info on the left, episodes on the right), Right now goes to the item at the same height in the other column instead of doing nothing.
- **Episode ▶ button.** It is now a real button: select it and press OK to play. OK on the episode row plays too, and Up/Down go episode to episode with the selection kept in the middle.
- **No background play on TV.** Leaving the player stops playback, as on any TV app. Pressing Home no longer opens picture-in-picture on TV, and the background-play switches are hidden in Settings on TV. Phones are unchanged.
- **TV home screen.** The app now registers with the TV launcher through its own entry (same banner).

## 0.17.1

**TV remote**
- **Home:** the Featured banner is now TV-sized (it filled the whole screen and hid the search box). Down from the top buttons goes to the search box, then the banner, then each row of posters in turn.
- **Posters and channels:** the small ♡ button no longer takes the selection on TV, so Up/Down/Left/Right move poster to poster and channel to channel without stopping on hearts or jumping to the menu bar. Add or remove favourites by holding OK on a poster or channel.
- **Movies and Series:** Down from the source chips goes to the Category button, and Up from the first row of posters goes back to it (it used to be skipped).
- Includes 0.17.0: centred lists with wrap-around, Live TV remote shortcuts, smart search in Movies/Series, and Back returning to your search results.

## 0.17.0

**TV remote**
- **Channel list and category list keep the selection in the middle.** The list moves under it, like a TV guide. Holding Up/Down scrolls quickly without falling behind.
- **Wrap-around.** Up on the first channel or category goes to the last one; Down on the last goes back to the first. (Channels wrap once the whole list is loaded.)
- **Live TV shortcuts.** Left on a channel opens the category list. Back from the channel list goes to the search/category controls (press Back again to leave). OK on the channel that is already playing opens it full screen. Channel up/down, next/previous and play/pause on the remote work on the Live preview.
- Movies and Series grids also keep the selected row in the middle.

**Search**
- **Smart search in Movies and Series.** Phrases like "best 90s comedies", "Tom Hanks films" or "movies like Inception" now give a ✨ Smart results row in the Movies and Series search too, shown first and limited to that screen's type. It needs TMDB to be set up; AI search is used when it's set up and TMDB can't read the words.
- **Back returns to your search results.** Opening a title from the Home search and pressing Back now brings you back to the same results, instead of an empty Home.

## 0.16.6

- **TV guide grid opens ready for the remote.** The selection now starts on the guide itself, so the arrows move through channels and programmes straight away, without first moving down from the top buttons.
- Includes 0.16.5: in Live TV, Up/Down go from channel to channel, and Down from the playlist URL box goes to the next option.

## 0.16.5

- **Live TV channel list on the remote.** Up/Down now go from channel to channel. Before, if the ♡ (favourite) button was selected, Up/Down jumped between the ♡ buttons and skipped the channels. Coming into the list from the top bar now selects the channel, not its ♡.
- **Add source form.** Pressing Down from the playlist URL box now goes to "Choose local M3U file" and the next options, instead of jumping to the menu bar at the bottom.
- Includes 0.16.2–0.16.4: Left/Right stay in their row, every screen opens with an item selected, and text fields no longer trap the remote.

## 0.16.4

- **Text fields no longer trap the remote.** After typing in a field (for example the playlist URL when adding a source), Up/Down now move to the field or button above or below, so you can reach "Save" with the remote.
- Includes 0.16.2 and 0.16.3: Left/Right stay in their row, and every screen opens with an item selected.

## 0.16.3

- **Every TV screen opens with a real item selected.** On some screens (such as Home) the selection sat on the scrolling page itself, so nothing was highlighted until you pressed a key. Now, whenever a page or list takes the selection, it goes to its first item on screen.
- Includes 0.16.2: Left/Right stay in their row on TV.

## 0.16.2

- **Left/Right stay in their row on TV.** Pressing Left or Right no longer jumps to an item in another row, such as from the top buttons down to the menu bar or from a Settings row to the bar. If there's nothing further that way in the row, the selection stays put, like a TV launcher. Up/Down are unchanged.
- Found by the Android TV emulator test, which now uses only remote keys, as on a real TV.

## 0.16.1

- **Home keeps your place on TV.** Home refreshes itself when you come back to it and when new rows arrive. On a remote that used to throw the selection to the top. It now stays on the same tile.
- **No touch handling on TV.** On TVs and boxes the player no longer sets up swipe, double-tap and pinch gestures; only the remote keys are used. Phones keep all gestures.
- Added an automatic Android TV emulator test that presses the remote in every direction on each main screen and reports any skipped item, wrong-way move or missing selection.

## 0.16.0

- **You can always see what's selected.** On TVs and boxes, the selected button, card, channel or row gets a bright outline and grows slightly, on every screen and in menus, pop-ups and the category list.
- **No more giant moving circle.** Button highlights were not limited to the button's shape, so they spread into a big circle. They now stay inside the button, on phones too.
- **Navigation doesn't jump or skip.** In Live TV channels, Movies, Series and the libraries, up/down moves exactly one row and scrolls the next one in, instead of leaping to another part of the screen. The selected item is kept on screen with a little space around it.
- **A screen always opens with something selected**, and if a list refreshes under the selection, the selection moves to an item that's on screen, not the top of the page.
- **Player:** the controls open with Play/Pause selected, and stay on screen while you move around them with the remote.
- **Shows up in the TV's own app list** (Android TV, Google TV, Fire TV) with a TV banner. It's the same app and the same APK as on phones.

## 0.15.3

- **Remote control keys in the player** (both players):
  - Play/Pause, Play, Pause and Stop work.
  - Fast-forward / Rewind (and Skip forward / back) jump 10 seconds.
  - Next / Previous and Channel +/− change channel in live TV. On a series, Next goes straight to the next episode. On a movie they skip 30 seconds.
  - With the on-screen controls hidden, the D-pad works like a TV: up/down change channel in live TV, left/right seek in movies and series, and OK shows the controls.
- Kids Home loads faster: its rows are kept for 10 minutes instead of being rebuilt every time Home opens.

## 0.15.2

- **Kids Home.** In a Kids profile, Home shows only children's content: rows built from your provider's kids, cartoon, animation and family categories (names recognised in many languages) for movies, series and channels, plus continue watching and favourites. With a TMDB key, it also adds Family movies, Animated movies, Shows for kids and Cartoon series, picked by TMDB's genres and age ratings (US PG or lower for movies) from titles your sources have, and leaves titles TMDB lists as horror, thriller or crime out of the provider rows. The "What should I watch?" button is hidden for kids. Adult content stays hidden everywhere.
- **Channel management.** In Live TV, touch and hold a channel to **rename** it or give it a **channel number**. Numbered channels come first, in number order, in Live TV and the TV guide. Touch and hold a category in the category list to **move it to the top**. Settings › Channel management has **Tidy channel names**, which hides country prefixes like "UK:", "|EN|" or "[US]" and decorative symbols but keeps quality tags like HD, and a reset. It works the same for Stalker, Xtream and M3U and survives source refreshes.

## 0.15.1

- **TV guide grid.** The guide button in Live TV now opens a full channels × time grid: every channel down the side and the next 24 hours across the top, with a line for "now" and a progress bar on what's airing. Drag or fling in any direction, use "‹ 2h", "Now" and "2h ›" to jump, and "♡ All / ♥ Favourites" to show only favourites. Tap a channel or what's on now to watch it full screen. Tap a later programme to set a reminder or record it, or an earlier one to open catch-up. It works with the remote too: up/down for channels, left/right for programmes, OK to open. It uses the same sources and categories you picked in Live TV, and loads guide data only for the rows on screen, so it opens fast on large playlists.
- **Automatic channel switching.** With Settings › Backup channels on, if a channel fails or freezes for 20 seconds, during the preview or full screen, the app switches to another copy of the same channel: an HD/FHD/backup feed in the same playlist, or the channel in your other sources. It tries up to 4 copies, then stops so it doesn't loop.

## 0.15.0

- **Kids profile always hides adult content.** Adult (18+) categories, channels and titles are hidden in a Kids profile on every screen: Live TV, Movies, Series, Home, search and suggestions. It recognises adult names in several languages and the provider's own adult flag when it sends one. Before, this filter only applied in some places.
- **Choose which profile opens at start.** Settings › Privacy & profiles › Profiles › "When the app starts": Ask who's watching, Open the last used profile, or Always open a profile you pick. With only one profile, the app just opens as before. Moving from a Kids profile to another one still needs the parental PIN.
- **Start with the TV** (TVs and boxes only): Settings › Start with the TV has switches to open the app when the TV turns on and when it wakes from standby, and where to open: the last channel full screen, Live TV, or Home. Android asks once to allow "Display over other apps", which it needs to open an app by itself. "When it wakes up" keeps a small notification while it's on.

## 0.14.6

- **Subscription expiry in Settings › Sources.** Each source now shows its end date right below the counts, for example "Expires 12 Jan 2027 · 37 days left". It turns amber in the last 7 days and red once it has expired. Works for Xtream, Stalker and M3U links from Xtream providers, whenever the provider reports a date.
- The date is checked with one small request at most every 6 hours, and again when you tap a source's refresh button (handy after renewing).

## 0.14.5

- **Update notifications.** When a newer version is published on GitHub, the app tells you when you open it and offers a **Download** button. The update downloads, then Android asks you to install it. It installs over the current app and keeps all your data. You can choose **Later** or **Skip this version**. The app checks at most every 6 hours.
- **Settings › Check for updates** checks right away and shows the version you have.
- The first time you install an update from inside the app, Android asks you to allow Aurea IPTV Player to install apps. This happens once.

## 0.14.4

### App log
- New **Copy log** button at the top of Settings › App log: copies the whole log so you can paste
  it into a chat or email (Share still works too).

## 0.14.3

### Actor pages show only their real films
- Tapping an actor now lists films and shows they actually star in. Cameos, guest and special
  appearances, playing themselves, dubbed voice roles and bit parts are left out.
- A same-title film in your source that lists a different cast is no longer shown as theirs.

### Hidden and locked categories stay hidden
- TMDB suggestions (Home rows, "More like this", actor pages, smart search) no longer show titles
  from categories you hid or locked.
- A title listed in several categories is hidden when any of them is hidden (before, only its
  main category counted).

### Touch and hold a category
- In Movies, Series and Live TV, touch and hold a category in the category list to:
  - **Hide this category**: gone from lists, search, Home and suggestions. Bring it back in
    Settings › Security & privacy › Hidden content.
  - **Lock with parental PIN**: shown with a 🔒; the PIN is needed to open it, and its titles
    stay out of search, Home and suggestions until it's unlocked (15 minutes). If no PIN is
    set yet, you're asked to create one. Choose **Remove parental lock** (PIN needed) to undo.

## 0.14.2

### Fix
- **Backup & restore opens again.** The screen crashed as soon as it opened (sending you back
  to Home) because two of its rows were built without their value line. It now opens normally.

## 0.14.1

### Settings
- **Backup & restore** now has its own heading on the main Settings screen, right under
  Sources. It's no longer listed inside Downloads & data.

## 0.14.0

### Backup & restore
- **Easy to find:** new **Backup & restore** entry on the main Settings screen (it was only
  inside Downloads & data).
- **What's saved:** your sources with their logins, API keys (TMDB, OpenSubtitles, Gemini),
  settings, profiles, favourites, watch history, Watch later, watched marks and parental controls.
  The backup screen now lists this.
- **Downloads are no longer included.** Downloaded videos and recordings (often gigabytes) are
  left out, along with the downloads list, so a restored phone never shows downloads that
  aren't there. Backups are now much smaller and faster.
- Two kinds, as before: **Portable** (password-protected, restore on any phone) and
  **This-phone** (no password, restores only on this phone). Restoring merges with what's already
  in the app. Older backups that included downloads still restore.

## 0.13.9

### Portal look-ups on mobile data
- Background portal look-ups (TMDB home rows, recommendations on Stalker sources) now also run
  on mobile data. They still pause while you're watching.
- To save data, turn on **Low data mode** (Settings › Downloads & data). Its description now
  explains everything it does: about 480p video with a smaller buffer, smaller posters, and
  background portal look-ups paused. Searches you start still run.

## 0.13.8

### Subtitle look
- Text colour and background colour are now dropdowns: a small colour dot with the colour's
  name, and a list to pick from. The row of colour circles was cut off on narrower phones.

### Stalker portal search is automatic
- The "Use portal search for Stalker" switch is gone. Searches you start yourself always look on
  the portal. Background look-ups (TMDB home rows, recommendations) still never run on mobile
  data, while you're watching, or with Low data mode on.

## 0.13.7

### Updates install over the previous version again
- Builds 0.13.4 to 0.13.6 were each signed with a different, throwaway key, so Android refused
  to install one over another ("App not installed"). The build now always signs with the saved
  project key and checks the result, so from this version on every update installs over the last
  one and keeps your data.
- **One last time:** back up (Settings › Backup & restore), uninstall the installed version,
  install 0.13.7, then restore.

No other changes since 0.13.6.

## 0.13.6

### Search
- "Show all" no longer seems to collapse while more results arrive. Each update redrew the
  results and moved focus back to the search box, so the page jumped to the top. Your scroll
  position is now kept while the list grows.

### About & disclaimer
- New **Settings › About & disclaimer**: app version, and a reminder that Aurea is a media player
  only. It includes no channels, playlists or IPTV services, and users are responsible for the
  content they add.
- The same notice is shown once on first launch.

### Project
- New README with the full feature list, download link, build steps and disclaimer.

## 0.13.5

### Renamed
- The app is now called **Aurea IPTV Player** (home screen, playback notification, lock screen).

### Smart search: more accurate results
- **Actor searches** ("shahrukh khan movies") list only films the actor really stars in:
  cameos, guest and special appearances, playing themselves (award shows, documentaries),
  dubbed voice roles (e.g. a Hindi dub of an English film) and bit parts are left out.
- **Same title, different film**: when your source gives a movie's cast and year, a result must
  match them. "Dilwale" (2015) no longer picks up "Dilwale" (1994). Sources without these
  details (many M3U playlists) are matched by title and year as before.
- **Genre searches** ("hindi comedy movies") put real comedies first. Romantic dramas that
  TMDB also tags as comedy (Dilwale Dulhania Le Jayenge, Kal Ho Naa Ho) are left out, and
  dramas with some comedy come after the pure comedies. Asking for "romantic comedy" or
  "comedy drama" still includes them.

### Smart search: steadier screen
- Results no longer shuffle while more are found: new titles are added at the end.
  Franchise lists ("harry potter in order") stay in part order.
- "Show all" stays open while results keep arriving (it used to collapse with every new find).
- "No matches" is no longer shown while smart search is still looking.

## 0.13.4

### Removed
- Android Auto support (car declaration, car browse list, car-mode override). Background play,
  the floating mini player, the notification, lock-screen and Bluetooth buttons all stay.

### Downloads and playback
- Start downloading the movie/episode that is still playing in the background or mini player:
  that playback now stops by itself (most accounts allow one stream).
- Downloads pause while something plays and resume by themselves when playback stops:
  - full-screen player closed: resume after about 6 s;
  - mini player paused or stopped: resume after about 20 s (buffering does not count as stopped);
  - a download added while watching now waits too (before, it ran alongside playback).
- Downloads you paused yourself are never resumed automatically.

### Faster-feeling results (mainly Stalker)
- Smart / AI search, actor pages and TMDB Home rows (trending, new releases, top rated) now fill in
  progressively: titles already in your library appear at once, portal finds are added one by one.
- Portal look-ups you're waiting on use a shorter gap between searches.

### Fixes
- TMDB Home rows no longer vanish after a source is switched off and on again. Rows built for more
  sources are shown filtered to the enabled ones; switching a source back on brings them straight back.
  "Because you watched" / "Top picks" behave the same way.

### Update repair
- Migration 209: TMDB Home rows rebuilt once (restores rows lost by the old bug). No data clearing needed.

## 0.13.3

Install it over 0.13.2. There's no need to clear data.

### Smart search results not appearing
- **Cause:** smart search found the titles (your log showed 35 Akshay Kumar films on the phone plus 5 on Stalker), but the row could be thrown away before it was shown. The app checked an internal "current search" value that other screen updates can reset.
- It now checks what's actually typed in the search box. If the box still holds those words, the row is shown.
- **While smart search works**, a line appears under the search box: "✨ Smart search · finding matching titles in your sources…". This makes it clear it's still working; checking many titles on Stalker can take several seconds.
- **New App log lines:**
  - `SEARCH SMART_ROW_SHOWN results=N`: the row appeared, with N titles.
  - `SEARCH SMART_ROW_SKIPPED reason=search_changed`: you changed the search before it finished.
  - `SEARCH SMART_NOT_UNDERSTOOD`: the words weren't recognised as a smart search (and AI search was off or unavailable).

### Recent searches
- The recent-search chips under the search box no longer disappear after your first search.

## 0.13.2

Install it over 0.13.1. There's no need to clear data.

### Series screen (portrait): episodes in their own scrolling box
- The page now scrolls as a whole, from top to bottom:
  1. Backdrop, series name, TMDB title, rating and three lines of plot.
  2. Season picker and download/watch-later/follow buttons.
  3. **The episode list in its own box**, about 60 % of the screen tall.
  4. Genres, trailer, cast photos, "More like this", and Fix match.
- **Inside the box:** swiping scrolls through episodes; long seasons stay inside the box.
- **Outside the box, or past the last episode:** swiping scrolls the page down to the cast and similar titles.
- The ↑ / ↓ jump buttons are now inside the episode box, so they move with it.
- **Landscape is unchanged:** details on the left, seasons and episodes on the right.

## 0.13.1

Install it over 0.13.0. There's no need to clear data.

### Gemini "error 503" (servers busy)
- **What it means:** 503 is Google telling the app its servers are overloaded for the moment. It's not a problem with your key or the app, and it's common on the free tier.
- **What AUREA does now:**
  - Waits briefly and retries twice (after about 1.5 and 4 seconds).
  - If it's still busy, tries up to three other Gemini "flash" models your key can use.
  - If they're all busy, shows "Gemini is busy right now… try again in a minute"; smart search and normal search keep working.
- **Key test:** "Save & test" no longer makes a busy service look like a bad key. It saves the key and says Google is busy, so AI search starts working as soon as Google recovers.
- **App log:** a new line `AI KEY_SAVED_SERVICE_BUSY` records when that happens (no key or search text).

## 0.13.0

Install it over 0.12.7. There's no need to clear data.

### Smarter search, for every source type
- **"Movies like X":** "drishyam like movies", "movies like interstellar", "similar to breaking bad series". Uses TMDB's recommended and similar titles.
- **Franchises in order:** "harry potter movie series in sequence", "fast and furious in order", "golmaal movies".
  - Results come in release order, with a number (1, 2, 3…) on each poster and a ✓ on the ones you've watched.
  - A missing number means your sources don't have that part.
- **Studios:** "marvel movies", "pixar", "yrf", "dharma", "ghibli", "netflix series".
- **Topics:** "time travel movies", "zombie series", "heist movies", "true story movies", "christmas movies", "cricket movies".
- **Mood words:** funny, scary, thrilling, emotional and similar words now count as genres.
- **Spelling-tolerant normal search:** "pathan" finds "Pathaan", "dilwale dulhaniya" finds "Dilwale Dulhania". This kicks in when the exact search finds little.
- **🎤 Voice search** on Home uses Android's own speech recognition. No extra permission is needed, and AUREA itself sends nothing.

### AI help with Google Gemini (optional, free key)
- **Setup:** Settings → Library & artwork → **Gemini API key**. Paste only the key from Google AI Studio; the project name and number aren't needed. Tap "Save & test", then "AI search" turns on.
- **AI search:** when smart search doesn't understand the words (three or more), Gemini does. For example "that movie where a man is stuck on Mars" or "hindi thrillers like drishyam but newer". Results appear as **AI picks**, showing only titles your sources have.
- **✨ What should I watch?** (Home, top bar): pick a mood, movie or series, and a language, and get picks from your own library.
- **Fixing messy titles:** when TMDB can't match a provider name (e.g. "TOP|IN 4K Pathaan HDCAM Dual"), Gemini works out the real title, then TMDB is searched again.
- **Saving your free quota:** answers are saved for 7 days, so repeating a search doesn't use any quota. If the free daily quota runs out, AI pauses for an hour and smart search carries on.

#### Privacy
- **Sent to Google:** only the words you typed, or one catalogue title when fixing a match.
- **Never sent:** provider addresses, usernames, passwords, MAC addresses, device IDs, watch history, or which provider you use.
- **The key:** stored encrypted on the phone and only ever sent to Google itself. It's never written to the App log, and backups encrypt it like the TMDB key.
- **App log:** AI lines (`AI KEY_OK`, `AI SEARCH_ANSWERED`, `TMDB MATCHED_WITH_AI`) contain counts only, never what you searched.
- **Google's free tier:** Google may use free-tier requests to improve its services. That's why nothing personal is ever sent.

## 0.12.7

Install it over 0.12.6. There's no need to clear data.

### Better matching of TMDB titles to your sources (all source types)
- **Spelling variants now match**, which is very common with Hindi and other Indian titles:
  - "Zamaana Deewana" = "Zamana Diwana", "Chaahat" = "Chahat", "Kuch Kuch Hota Hai" = "Kuchh Kuchh Hota Hai", "Kabhi Haan Kabhi Naa" = "Kabhi Haan Kabhi Na".
  - Short titles also need the same release year, so "Darr" isn't mistaken for "Door".
  - Applies everywhere TMDB titles are looked up: smart search, actor pages, "More like this", Home rows and recommendations.
- **Xtream and M3U:** checked against the catalogue saved on the phone.
- **Stalker:** if the portal search finds nothing with TMDB's spelling, AUREA tries once more with a simpler spelling ("Chahat" for "Chaahat"), because portal search only matches the exact letters. Titles found are saved as before.
- Smart search now shows up to 40 matches (was 20) and may use a few more portal searches on Stalker. Actor pages likewise.

### Search results as a poster grid
- Home search now shows results as a grid of posters instead of long sideways rows, the way Netflix and Prime search looks.
- This applies to Smart results, Movies, Series and Channels.
- The first rows show straight away; tap "Show all" for the rest.

## 0.12.6

Install it over 0.12.5. There's no need to clear data.

### Stalker: "More like this", actor pages and smart search now search the portal
- **Cause:** portal searches were held back whenever a playback session was kept for the mini-player, even a paused one (background play is on by default), and whenever the phone was on mobile data. So on Stalker these screens only ever checked the few titles already saved on the phone.
- Screens you open yourself ("More like this", an actor's page, smart search) now always search the portal for the titles they need. That's a handful of searches, done one at a time.
- Home rows and recommendations (built in the background) still wait for Wi-Fi, but now only pause while something is **actually playing**. If they had to wait, they try again in 30 minutes instead of 12 hours.
- **New App log line:** `TMDB LIBRARY_MATCH` shows how many titles were found on the phone, how many portal searches ran, how many found something, and why searches were skipped. No titles are logged.

### App log
- Download entries no longer show titles when "Titles in log" is off.

## 0.12.5

Install it over 0.12.4. There's no need to clear data.

### TMDB details look like part of the app
- The TMDB details on movie and series screens are no longer inside a boxed card. They sit directly on the page, in line with the title and buttons.
- The cast and "More like this" rows now scroll right to the screen edges. The first item lines up with the text.
- "More like this" posters are now the same size as on Home, instead of small thumbnails.

### Tap an actor to see their titles
- In the Cast row, tap any actor or director to open their page:
  - Their photo, what they're known for, year and place of birth, and a short biography (tap it to read more).
  - **Movies in your library** and **Series in your library**: everything of theirs that your sources have, newest first. Tap a poster to open it.
- Works for all source types; Stalker uses the same careful portal search as the Home rows.
- Talk-show and awards appearances (where they appear as themselves) are left out.

## 0.12.4

Install it over 0.12.3. There's no need to clear data.

### TMDB rows and recommendations now work for every source type
- **Xtream and M3U:** checked against the catalogue saved on the phone, as before. Matching is now more tolerant of punctuation, so "Spider-Man: No Way Home" also finds "Spider Man - No Way Home".
- **Stalker:** the full catalogue isn't stored on the phone, so AUREA asks the portal's own search for just the titles it needs:
  - About 90 searches at most per rebuild of the Home rows, 60 for "Because you watched", and 12 for "More like this". They run one at a time with short pauses.
  - Only on Wi-Fi, and never while something is playing.
  - Titles found are saved, so they're never searched again. Titles the portal doesn't have are skipped for 3 days.
  - Can be switched off: Settings → Library & artwork → "Use portal search for Stalker".
- **Rows update after a source refresh.** Home rows are now rebuilt after a source refresh too, so new arrivals appear sooner. The old rows stay on screen while the new ones are built.

### Smart search
Type the kind of thing you want into the Home search:
- "shah rukh khan latest movies", "best tom hanks movies", "christopher nolan movies"
- "hits of 2000 hollywood", "90s bollywood comedy", "top rated sci-fi movies 2010s"
- "new horror series", "best korean drama series", "latest tamil movies"

AUREA works out the actor or director, years or decade, industry or language (Hollywood, Bollywood, Tollywood, Kollywood, Korean…), genre and order (latest, hits, best, popular). It asks TMDB, then shows a **"Smart results"** row with only the titles your sources have. Normal search results still appear below it. It also copes with small spelling slips in actor names, e.g. "shhrukh khan".

### Watch later
- Add movies and series to **Watch later** with:
  - the "Watch later" button on a movie's details screen;
  - "+ Watch later" on a series screen;
  - a long-press on any poster.
- It's a separate list from Favourites, with its own **Watch later** row on Home, right after Continue watching.
- Movies leave the list by themselves once you've finished them.
- Each profile has its own list, and it's included in backups along with watched marks and per-series audio/subtitle choices.

## 0.12.3

Install it over 0.12.2. There's no need to clear data.

### Series screen
- **Fixed: seasons and episodes disappeared** in both orientations. Once TMDB started working, its details box grew so tall that the episode list was squeezed down to nothing. Now:
  - **Portrait:** a short TMDB summary (title, rating, three lines of plot). "More · cast, trailer, similar titles" opens the full details.
  - **Landscape:** details on the left (scrollable), and seasons and episodes on the right.
- **Series backdrop:** the series now shows a wide picture at the top, from TMDB or else from your provider.

### TMDB details (movies and series)
- **Matched title and year shown at the top**, e.g. "Oppenheimer (2023)", so you can confirm TMDB found the right one. If not, use "Wrong or missing? Fix match".
- **Cast with photos**, Netflix/Prime style: a sideways row of round photos with each actor's name and character. The photos are small and only load when shown, so the effect on speed and data is minor.
- **"More like this · in your library" is now a row of posters** instead of a text list. It only shows titles your sources actually have, with better title and year matching so remakes aren't mixed up.
- **Trailers play inside the app** in full screen, using YouTube's own embedded player. "Open in YouTube" is still there for the few videos whose owners don't allow playback in other apps.
- Movie details now use TMDB's wide backdrop at the top when available.

### Home
- **Recommendations from what you've watched:**
  - "Because you watched …" rows for your two most recent titles.
  - A "Top picks for you" row mixing suggestions from up to eight recent titles.
  - Only titles your sources have, and never anything you've already watched.
  - Separate for each profile.
- **New TMDB rows, limited to what your sources have:** Trending movies this week, Trending series this week, New releases, New series, Top rated movies, Top rated series.
- These rows are built in the background the first time and saved for 12 hours, so Home opens instantly afterwards. A row only appears if your sources have at least 3 of its titles.

## 0.12.2

Install it over 0.12.1. There's no need to clear data.

### TMDB works again
- **Cause:** Android's text-pattern engine is stricter than the one on a PC. Two patterns used to clean titles before searching TMDB were rejected on the phone, so every lookup failed before it even contacted TMDB. Your key and connection were fine all along (your log shows `KEY_OK`).
- The same problem would have broken **M3U catch-up** links. That's fixed too.
- Every pattern in the app is now checked with Android's own engine before each release.
- A TMDB lookup can no longer fail silently. Any error now appears on the details screen and in the App log (`LOOKUP_FAILED`).
- "Wrong or missing? Fix match" works again; it hit the same error.

### Turning sources off and on
- Turning a source off now only hides it. Its channels, categories, movies, auto-refresh schedule and last-refresh time are all kept.
- Turning it back on shows everything immediately, with no refresh needed.
- It only refreshes quietly in the background if it was last refreshed longer ago than its auto-refresh interval, or more than a day ago when auto refresh is off.

### Refresh reliability
- Source refreshes now run one at a time. Before, several refreshing at once (for example right after an update, plus a manual tap) could fail with "database is locked".

### App log
- Event names are no longer mistaken for secrets and hidden as `<token>`.
- **Titles of what you watch are hidden by default.** When sending a log for help, tap "Titles in log" at the top of the App log to include them. This is needed to diagnose TMDB matching.

## 0.12.1

Install it over 0.12.0. There's no need to clear data. After updating, every source refreshes once in the background, so M3U playlists get sorted again.

### APK size
- The APK is much smaller. Two causes:
  - The video engine (VLC) was included four times: for 64-bit phones, 32-bit phones, and two kinds of PC emulator. Only the two phone/TV-box copies are kept now.
  - Those engine files were stored uncompressed. They're compressed now.

### Casting
- **TV stopping and the phone taking over.** When the TV connection dropped, even for a moment, the phone started playing straight away. That opened a second connection to the provider, which ended the TV stream for good on one-connection accounts. Now:
  - The app waits 8 seconds for the TV to reconnect.
  - If the TV comes back, it carries on.
  - If it doesn't, the phone shows "Casting ended · tap ▶ to continue on this phone". It never starts playing by itself.
- **Auto next episode while casting.** When an episode finishes on the TV, the phone shows the 10-second "Next episode" prompt and the next episode plays on the TV.
- The App log now records why the TV stopped (finished / error / stopped / replaced), to help diagnose future problems.

### M3U playlists
- **Live channels wrongly shown as movies and series.** Channels with stream links (.m3u8 / .mpd / .ts) are always Live TV now, even when their group is called "Movies" or "Series". This matches TiviMate. For example, the iptv-org US list now gives about 1,500 live channels and 2 movies, instead of about 1,200 live channels plus fake movies and series.
- **Importing a playlist file failing.** AUREA now keeps its own copy of the file you pick, so it no longer depends on the file app allowing long-term access (Downloads, Drive, WhatsApp, file managers). The copy is deleted when you delete the source.

### Live TV
- **Landscape opened to a blank screen.** The channel list now shows straight away, with search, categories and the source filter. Use ☷ to hide or show it.
- **Landscape full-screen button.** ⛶ is now in landscape too and opens the full player, with brightness/volume swipes, tracks and Cast.
- **Guide button** now turns the screen to landscape, showing channels with their programme timeline. It used to open an old TV-style screen with no categories and an old player.
- **Categories disappearing after disabling and re-enabling a source.** The category list now rebuilds right away when you come back to Live TV.

### TMDB
- If TMDB has no key or is switched off, the details screen now says so and links to the setting, instead of showing nothing.
- "Wrong or missing? Fix match" checks for a key first and can no longer close the screen.
- Series names ending in "S01" or "Season 2" are now cleaned before searching.

## 0.12.0

Install it over 0.11.1. There's no need to clear data: the update repair runs on first launch.

### Sources
- **Check source** (long-press a source, then Check): shows whether login worked, the account expiry date and days left, connections in use out of your limit, the account status, item counts, and how many guide programmes are loaded.
- **Expiry warnings:** you get a notification 7, 3 and 1 day before a subscription ends. This works for Xtream and Stalker, where the provider reports an expiry date.

### Live TV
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

### Movies & series
- **✓ watched marks** on episodes, plus a progress bar and minutes left on unfinished ones. Long-press an episode for "Mark as watched / not watched" or "Mark all earlier episodes watched".
- **Next episode in 10 s** prompt at the end of an episode, with Play now and Cancel buttons.
- **Continue watching:** long-press now offers "Mark as watched".
- **Two new sorts:** Top rated and Release year. These only work where the provider sends ratings or years; titles without them go to the end.

### Player
- **Volume boost** (+50 % / +100 %) for quiet streams, in both players.
- **Audio delay** to fix lip-sync, in the VLC player.
- **Screenshot** saves the current frame to Pictures/AUREA.
- **Per-series audio and subtitle choice:** pick a language once and every episode of that series uses it.

### Downloads
- **Delete downloads after watching** (optional): finished downloads are removed 12 hours after you watch them.

### Privacy & storage
- **Kids profile:** creating one asks you to set a parental PIN if you don't have one yet. Adding profiles from a Kids profile now needs the PIN.
- **Storage used** page (Settings, Downloads & storage). It shows space used by downloads, artwork, the TV guide, temporary files and the catalogue, with clear buttons for the parts that rebuild themselves.

### Reliability
- Crash reports now go into the App log: the screen you were on and the code location. No personal data or credentials are recorded.

### Not in this version
- Channel number keypad: kept for the TV app.
- Pausing and rewinding live TV: this needs local recording of the live stream, so it's planned separately.
- Saving downloads to an SD card: existing downloads would need to be moved safely first, so it's planned separately.
- Choosing download quality, and grouping duplicate titles as versions: planned.
- Audio delay in the built-in (Media3) player: Media3 doesn't support it. Use the VLC player for lip-sync fixes.

### Fixes
- Casting stopped when you left the app: while the phone streams to the TV (provider streams and downloads), a "Casting to TV" notification now keeps the stream going in the background and with the screen locked. It has a Stop casting button and closes by itself when casting ends.
- Nothing playing on the TV: if you opened a title while already casting, it also started on the phone. That opened a second connection to the provider, so accounts with a one-connection limit dropped the TV stream. Now the title goes to the TV only.
- App log no longer shows request headers that some playlists attach to stream links.
- Stalker Live TV categories disappearing: refreshing the Movies/Series directory was deleting the Live TV category list, because both are stored in the same table. That no longer happens. If the list is already missing, Live TV fetches it again from the portal automatically.
- Live TV showing no channels (seen with Stalker): a saved category or source filter that no longer matches the provider (for example after the portal renumbers its genres) is now reset to All channels automatically.

### Update repair (runs once)
- Live TV source and category filters are reset to All channels.
- Finished items in your watch history get ✓ marks straight away.

## 0.11.1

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

## 0.11.0

Includes everything in 0.10.91–0.10.99.

### Updates now behave like a fresh install, without clearing data
The first time a new version opens, a one-time repair runs in the background (`data/UpdateRepair.kt`).

**Kept:**
- sources and logins
- favourites
- watch history
- downloads
- settings and profiles

**Repaired or rebuilt:**
- database leftovers from older versions: stray search-index rows and unfinished catalogue scans;
- settings whose meaning changed between versions (one-time migrations);
- background refresh jobs, queued again with the new version's code;
- every enabled source, refreshed once so its catalogue is rewritten by the new code (this needs a network connection).

The App log shows `APP_UPDATED from=… to=…` with what was repaired.

From 0.11.0 on this runs automatically on every update. When a release changes the meaning of a saved setting, that release adds one line to the migration list.

## 0.10.99

### Stalker counts (same method as 0.10.85)
- **Cause:** in 0.10.95 I switched off the background job that opens page 1 of every category. I took it for a full download, but it was the light "category warm-up" (one request per category, the same pattern as TiviMate in your capture). Without it, only the header totals were left, and some portals put a page-style figure there.
- **Fix:** the warm-up is back. It runs in the background after setup and refresh, and never blocks adding a source.
- Counts use 0.10.85's own rules:
  - a dedicated Movies or Series section total when the portal reports one;
  - otherwise the sum of the per-category totals, shown with "~" because categories can overlap.
- The source list updates once the warm-up finishes (reopen Settings › Sources).

### Android Auto
- **Buttons on the car screen:**
  - Play/Pause.
  - Previous/Next channel while watching Live TV.
  - Back 10 s / Forward 10 s for movies and episodes, and for Live channels that allow rewinding.
- **Always available in the car:** while Android Auto is connected, the media session is kept for anything playing, even if Background play is off for that type, so the car always shows controls.
- **Browsing:** Android Auto can browse Live TV channels and play them as audio (cars don't show video).
- Android Auto connections are recorded in the App log (AUTO).
- **Sideloaded APK:** Android Auto only lists apps installed from Play unless you enable it. On the phone: Android Auto settings → tap "Version" 10 times to unlock developer settings → ⋮ → Developer settings → turn on "Unknown sources". Then reconnect to the car.

## 0.10.98

Includes 0.10.97's fix for adding sources.

### Stalker Live TV not showing
- **Cause:** the Live TV source filter saved a list of the sources that were switched on, so any source added later started out hidden. A deleted and re-added Stalker portal got a new number and so was hidden. The channels had loaded (5,120 in your log); they just weren't listed.
- **Fix:** the filter now saves only the sources you switched off, so new sources show by default. The old list is reset once.

### Stalker counts
- Setup and refresh now read the portal's own totals for Movies and Series again, one request per section, without downloading every title. Older versions did this as part of the full download, which is why the counts were correct before.
- The source list shows, for example, "Stalker · 5,120 live · 41,800 movies · 3,100 series". The add-source and refresh messages show the same summary.

### Casting
- **Why it didn't work:** with Google's standard Cast receiver, only public M3U links without headers or logins were allowed. Every Stalker, Xtream and credentialed M3U item was refused before anything was sent to the TV, and nothing was logged.
- **New phone relay:** the TV plays from the phone over Wi-Fi, and the phone fetches from the provider with the right headers.
  - Your login and password never go to the TV.
  - HLS playlists are rewritten so every piece goes through the phone, with the access headers the Cast receiver needs.
  - Xtream live `.ts` streams are switched to the panel's `.m3u8` version, because Chromecast can't play raw TS.
- **Requirement:** the phone and TV must be on the same Wi-Fi. A VPN on the phone may block local connections.
- **Logging:** every Cast step (session start/end, load request and mode, TV player error, timeout, failure reason) now goes to Settings › App log under CAST.
- **Format limits:** MKV/AVI movies may not play on older Chromecasts; that's a limit of the TV device, and the log will show it.

## 0.10.97

### Adding a source failed for every type
- **Cause:** deleting a source left its rows behind in the search index. Those leftover rows could never be cleaned up, because the delete compared a number against text and so matched nothing. The next source to be added reused the same internal row numbers, and saving its catalogue failed with `SQLiteConstraintException (code 19)`, as shown in your App log.
- **Fix:**
  - Search-index rows are now removed by their row number when a source is deleted, refreshed or cleared.
  - Leftover rows from older versions are cleaned up automatically the next time a source is saved or refreshed.
  - You don't need to clear app data or reinstall.
- The first attempt in your log ("No valid Stalker handshake found") was a separate connection error. The second attempt got past it and then hit the issue above.

## 0.10.96

Includes everything in 0.10.91–0.10.95.

### Search on the provider side, checked against your TiviMate captures
- **Stalker:** searches the portal itself, as TiviMate does (`get_ordered_list&category=0&search=…`), so titles you haven't loaded can still be found.
  - **New:** portals with a separate Series section are searched there too, at the same time. Before, only the Movies (vod) section was searched, so series could be missed.
  - Applies to Home search and to the Movies and Series search boxes.
  - Removed the "Still indexing" message, since the app no longer bulk-indexes Stalker.
- **Xtream:** there is no real search request in Xtream; TiviMate searches its own downloaded copy of the full lists.
  - Once the full lists have loaded, search uses that complete local copy instantly and asks the provider nothing.
  - While a source isn't fully loaded yet (first import still running, or it failed), search now checks the provider's whole list. Before, it stopped after the first 3,000 entries.
- **Live TV:** channel lists are always loaded in full (as in TiviMate), so local search covers every channel.
- Each provider search is recorded in Settings › App log.

## 0.10.95

Includes everything in 0.10.91–0.10.94.

### Blank strip at the top, now fixed in the players too
- The movie/episode player (Media3), the VLC player and Live TV now always draw edge to edge.
- In portrait they pad themselves from the current status-bar size, so leaving full screen can't leave a gap.

### On/off switches show their state
- Every switch is now green with a white knob when on, and dark with a grey knob when off.
- Security's "Biometric unlock" and "Hide in recent apps" are proper switches now, instead of "· On/Off" buttons.

### Categories and loading, TiviMate style (checked against your captures)
- **Xtream:** TiviMate makes the same 6 bulk requests this app makes (categories plus full lists for Live, Movies and Series, in parallel). The differences are fixed:
  - On a first import, categories are listed as soon as they arrive, before any titles.
  - Opening a category whose titles aren't loaded yet fetches only that category (`get_vod_streams&category_id=`) and shows it.
- **Stalker:** TiviMate fetches only category lists, then pages when you open a category. The app now does the same:
  - Adding or refreshing a source fetches the Movies and Series categories and stops. It no longer samples every category or bulk-indexes every title in the background, and any leftover background index job from older versions is cancelled.
  - When the portal has a separate Series module, the type=vod categories are listed as Movies straight away.
  - Opening a category shows the first 2 pages straight away; more load as you scroll.
- **"All" is at the top** of the Movies and Series category menus, as it already was in Live TV. "Clear Recently Played" moved to the bottom.
- **Provider-side search:** still on. Stalker searches the portal and Xtream searches the provider's list, and the results are merged with what's already loaded.

## 0.10.94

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

## 0.10.93

Includes everything in 0.10.91 and 0.10.92.

- **Downloads:**
  - Swipe a finished download left to delete it; long-press also works.
  - Swipe a download that's still in progress left to cancel it.
  - The top of the screen shows storage used and free space.
  - The refresh button is gone, because the list updates by itself.
- **Home:** "Continue watching" is now the first row.
- **Player (VLC and Media3):**
  - Double-tap the right or left side to jump 10 seconds forward or back.
  - Keep tapping to add 10 seconds per tap; a bubble shows the total.
  - The middle of the screen still pauses and plays.
- **Search:** each search box keeps your recent searches as chips. Tap one to search again, or tap × to remove it.
  - Covers Home, Live, Movies and Series. Each screen keeps its own list.
  - A search is saved after you pause typing, so each letter you type is not stored.
- **Loading:** Movies, Series and Live show grey placeholder tiles while loading, instead of a "Loading…" message.
- **Backup & restore:** redesigned as simple rows. Automatic backups is now an on/off switch, with folder, frequency and number of backups to keep below it.
- **Data usage:** redesigned.
  - Pick the source and activity.
  - Today, this week and this month each show a usage bar; tap one to set its limit.
  - "Warn me at" sets alerts.

## 0.10.92

Includes everything in 0.10.91.

### Less text
- Rewrote about 80 on-screen messages, hints and dialogs to be short and plain. Affected screens: Downloads, Settings, Live TV, Library, Search, Backup, Security, Data usage, Add source, Player and Details.
- Removed explainer paragraphs:
  - "OFFLINE VIEWING" label and long empty-state text in Downloads;
  - the Series "offline downloads support…" note, which was also out of date;
  - the Add-source intro and the M3U instructions block.
- Removed the leftover download debug-log code from Downloads.

### Small UX fixes
- In Downloads › Needs attention, tap a title to remove its broken entry. Before, these items had no action.

### Provider compatibility
- Xtream panels that allow only HLS (`allowed_output_formats` without `ts`) now play Live as `.m3u8` instead of failing on `.ts`.

## 0.10.91

### Downloads: resuming fixed for all sources
- **Xtream:** the provider's CDN gives no file fingerprint (ETag), so after an error the app used to fall back to a cache that started again from 0 %. It now always resumes the same partial file. Each resume checks a 64 KB overlap so a different file is never stitched onto the saved part.
- **Network changes (mobile data ↔ Wi-Fi):** a dropped connection no longer ends the download. The app clears the dead connections, waits up to 3 minutes for a working network (unmetered only when Wi-Fi-only is on), then continues from the saved bytes. It can reconnect up to 40 times in one run.
- **Background retries:** raised from 4 to 25 attempts, with increasing waits between them.
- **Expired links (Stalker and Xtream redirects):** an HTTP 401, 403, 404 or 410 in the middle of a download now fetches a fresh link and keeps the saved progress.
- **File check before downloading:** the app now asks for only the first 128 KB to read the file size, instead of starting a full download. This avoids clashing with providers that allow only one connection.
- **Notifications:** a "Download failed" notification now appears only after all retries have run out.

### One app log
- Replaced the separate download problem log, the playback diagnostics and the TV "VOD catalogue diagnostic" with one log: **Settings › App log**.
- **What it records:**
  - sources added, edited or deleted;
  - catalogue refresh started, finished or failed;
  - connection tests;
  - stream links prepared;
  - which player started (VLC or Media3), fallbacks and playback errors;
  - downloads queued, paused, resumed, reconnecting, link refreshed, completed or failed.
- **Buttons:** Share (also copies the log) and Clear. The log keeps about the last 2,500 lines.
- **Privacy:** before anything is written, the log removes:
  - every saved username, password and MAC address;
  - tokens, cookies, serial numbers and device IDs;
  - e-mail addresses;
  - full URLs (only the server name is kept).
- Old log files are deleted on first launch.

## 0.10.89

### Playback
- Xtream start-up: removed an extra server request before every movie/episode
  (get_vod_info / get_series_info) when the file type is already known; it is now
  only used when a first attempt fails. Pre-buffer before VLC starts reduced from
  4 s to 1.5 s; Media3 starts after 1 s of buffer.
- Skip intro no longer guesses. It appears only after you skip a series' intro once
  yourself, then jumps to exactly that point on later episodes. Resume jumps are no
  longer mistaken for intro skips. Long-press the button to forget. Old guessed
  markers were reset.

### Player
- New layout for both players: large play/pause in the centre with 10 s back/forward
  (movies) or previous/next channel (live) either side; thin timeline; icon-only
  actions (subtitles, audio, speed, picture size, full screen, more).
- Info panel under the video: removed labels, hints and empty placeholders; TMDB box
  hidden when TMDB is not set up.

### Screens
- Movie page: Play/Resume · Start over · Download · Cast · Open with in one icon row.
- Settings: sources are on the first Settings screen (Add source on top, then each
  source as one line: on/off switch, refresh, edit, delete, ⋮ for extras); other
  settings are one tap away as icon rows. Background play rows no longer say
  "default"/"override".
- Add source: tapping M3U / Xtream / Stalker / file opens its form straight away.
- Live TV categories: single-tap list (All channels, Recently played, categories);
  provider on/off switches only when more than one provider exists.
- Live TV: the bottom tab bar hides while a channel plays.
- Downloads: debug log buttons moved behind ⋮; explanatory text removed.
- Bottom menu: tab changes are instant (no slide), other screens cross-fade, so the
  bar no longer moves.

### 0.10.90
- Settings > Playback: removed the long per-category background-play list. Only the
  Live TV / Movies / Series switches remain and they now apply to every category
  (old per-category choices are ignored).
- Reverted the 0.10.89 change that hid the bottom tab bar while a Live channel plays.

## 0.10.88

### Low data mode (Settings > Downloads & data > LOW DATA MODE)
- On/off switch, plus "Only on mobile data" (default on: switches itself off on Wi-Fi).
- Caps streams at ~480p / 1.5 Mbps when the stream offers lower qualities (HLS/DASH),
  in both players; shorter read-ahead buffer for movies/episodes; smaller TMDB artwork.
- Single-quality streams (most live TS channels) cannot be reduced by the app.

### Smart downloads (Settings > SMART DOWNLOADS)
- Pause downloads while watching (default ON): downloads stop with their partial bytes
  kept when you start any online playback, and resume ~6 s after you stop. Fixes
  "can't watch while downloading" on one-connection accounts. Downloads you paused
  yourself are never auto-resumed. Survives app restarts.
- Download on Wi-Fi only / only while charging / overnight (1 am - 7 am).
- Series page: "Download season…" (a season or all seasons; saved episodes skipped).
- Series page: "Follow series" - checks about every 12 h, notifies about new episodes
  and (switch in Settings) downloads them automatically.

### Live TV (Live TV > selected channel > "Full guide · Catch-up · Record · Remind")
- Full guide including past programmes (Xtream sources: provider archive table).
- Catch-up: ▶ marks archived programmes; "Start over" for the programme on now.
- Record: now (until the programme ends) or scheduled; files appear in
  Downloads > Live TV recordings (play / delete) and are included in backups.
- Reminders: notification 2 minutes before a programme.

### Player
- Skip intro (series): button in the first 4 minutes; learns each series' intro end
  from your skips/seeks and jumps exactly there on later episodes. Switch in Settings.
- Auto subtitles: when a title has no subtitle, the best OpenSubtitles match in your
  subtitle language is downloaded and enabled automatically (needs your key). Switch in Settings.

### TMDB
- "Watch trailer" (YouTube) on movie and series pages.
- "More like this": TMDB recommendations that exist in YOUR sources are tappable.
- Ratings were already shown and remain.

### Profiles (Settings > Security & privacy > Profiles)
- Up to 5 profiles, each with its own Continue Watching / resume points.
- Kids profile hides adult-named categories/titles; leaving it asks for the parental PIN
  (when one is set). Favourites remain shared.

### Backup
- Backups now include the new settings, followed series, intro markers, profiles and
  every profile's history (recordings were already included).

### Already present before this version (verified, unchanged)
- Continue watching, auto-play next episode, parental PIN/locked categories,
  app lock, encrypted backup & scheduled backups, TV-style EPG grid on TV.

## 0.10.87

### Build fixes (these stopped 0.10.86 from compiling)
- `SourceMediaResolver` was used without an import in MobileLiveActivity,
  MobilePlayerActivity, MobileVodDetailsActivity, PlaybackKeepAliveService and
  VlcFallbackActivity ("Unresolved reference" errors). Imports added.
- `UnifiedPlayerChrome`: `minWidth/minHeight` do not exist on MediaRouteButton
  (it is a View, not a TextView). Changed to `minimumWidth/minimumHeight`.
- The whole app source was type-checked with the Kotlin 2.2.21 compiler against
  API-accurate stubs of every library: 0 errors.

### Xtream playback (based on the TiviMate captures)
- The panel answers `/movie/user/pass/id.mkv` with a 302 to a CDN URL carrying a
  fresh token each time; TiviMate re-requests the ORIGINAL URL for every seek.
  LibVLC re-used the first redirected (expiring) URL, so seeking/starting MKV
  files failed. New `LocalStreamProxy`: LibVLC now plays a loopback URL and every
  request (including each Range/seek) is replayed against the provider URL,
  following the redirect afresh, with identity encoding and the source User-Agent.
- Only one upstream transfer is kept per item and VLC's connection is closed
  before the Media3 fallback starts: the account in the capture has
  `max_connections: 1`, so overlapping connections were rejected.
- Stream URLs use the server address you typed (as TiviMate does). `server_info`
  is only used on a recovery retry; panels often advertise a stale host there.
- `direct_source` is no longer preferred over the standard Xtream route (it often
  holds the panel's private upstream address).
- Plain HTTP is always allowed (the provider API and CDN in the capture are HTTP;
  previously an HTTPS-entered source could block the HTTP CDN redirect).
- Live: VLC auto-reconnect enabled, network cache 2.5 s (was 1.2 s); VOD 4 s.

### Subtitles / TMDB
- OpenSubtitles search now pre-fills a cleaned title ("EN - Title Extended (2005)"
  becomes "Title" + year 2005), sends the year, and uses your device language plus
  English by default (the VLC player was hard-coded to English).
- TMDB: when the provider supplies a TMDB/IMDb ID that matches, the 8-24 title
  searches are skipped (1 request instead of up to ~30); fewer detail fetches.
  Both the v3 API key and the v4 "API Read Access Token" are accepted.

### Build script
- New one-click `BUILD-APK.bat`: downloads Java 17 + Android SDK if missing,
  accepts licences, writes local.properties, builds from a short virtual drive
  path, copies `AUREA-IPTV.apk` beside the script, optional USB install.
- Old historical notes and scripts moved to docs/history.

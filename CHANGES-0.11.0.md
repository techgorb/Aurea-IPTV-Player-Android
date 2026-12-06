# AUREA IPTV Player 0.11.0
Includes everything in 0.10.91–0.10.99.

## Updates now behave like a fresh install, without clearing data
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

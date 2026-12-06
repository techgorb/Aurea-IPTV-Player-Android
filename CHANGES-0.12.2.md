# AUREA IPTV Player 0.12.2

Install it over 0.12.1. There's no need to clear data.

## TMDB works again
- **Cause:** Android's text-pattern engine is stricter than the one on a PC. Two patterns used to clean titles before searching TMDB were rejected on the phone, so every lookup failed before it even contacted TMDB. Your key and connection were fine all along (your log shows `KEY_OK`).
- The same problem would have broken **M3U catch-up** links. That's fixed too.
- Every pattern in the app is now checked with Android's own engine before each release.
- A TMDB lookup can no longer fail silently. Any error now appears on the details screen and in the App log (`LOOKUP_FAILED`).
- "Wrong or missing? Fix match" works again; it hit the same error.

## Turning sources off and on
- Turning a source off now only hides it. Its channels, categories, movies, auto-refresh schedule and last-refresh time are all kept.
- Turning it back on shows everything immediately, with no refresh needed.
- It only refreshes quietly in the background if it was last refreshed longer ago than its auto-refresh interval, or more than a day ago when auto refresh is off.

## Refresh reliability
- Source refreshes now run one at a time. Before, several refreshing at once (for example right after an update, plus a manual tap) could fail with "database is locked".

## App log
- Event names are no longer mistaken for secrets and hidden as `<token>`.
- **Titles of what you watch are hidden by default.** When sending a log for help, tap "Titles in log" at the top of the App log to include them. This is needed to diagnose TMDB matching.

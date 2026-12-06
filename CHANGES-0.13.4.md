# AUREA IPTV 0.13.4

## Removed
- Android Auto support (car declaration, car browse list, car-mode override). Background play,
  the floating mini player, the notification, lock-screen and Bluetooth buttons all stay.

## Downloads and playback
- Start downloading the movie/episode that is still playing in the background or mini player:
  that playback now stops by itself (most accounts allow one stream).
- Downloads pause while something plays and resume by themselves when playback stops:
  - full-screen player closed: resume after about 6 s;
  - mini player paused or stopped: resume after about 20 s (buffering does not count as stopped);
  - a download added while watching now waits too (before, it ran alongside playback).
- Downloads you paused yourself are never resumed automatically.

## Faster-feeling results (mainly Stalker)
- Smart / AI search, actor pages and TMDB Home rows (trending, new releases, top rated) now fill in
  progressively: titles already in your library appear at once, portal finds are added one by one.
- Portal look-ups you're waiting on use a shorter gap between searches.

## Fixes
- TMDB Home rows no longer vanish after a source is switched off and on again. Rows built for more
  sources are shown filtered to the enabled ones; switching a source back on brings them straight back.
  "Because you watched" / "Top picks" behave the same way.

## Update repair
- Migration 209: TMDB Home rows rebuilt once (restores rows lost by the old bug). No data clearing needed.

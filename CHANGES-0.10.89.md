# AUREA IPTV Player 0.10.89 - faster start and cleaner UI

## Playback
- Xtream start-up: removed an extra server request before every movie/episode
  (get_vod_info / get_series_info) when the file type is already known; it is now
  only used when a first attempt fails. Pre-buffer before VLC starts reduced from
  4 s to 1.5 s; Media3 starts after 1 s of buffer.
- Skip intro no longer guesses. It appears only after you skip a series' intro once
  yourself, then jumps to exactly that point on later episodes. Resume jumps are no
  longer mistaken for intro skips. Long-press the button to forget. Old guessed
  markers were reset.

## Player
- New layout for both players: large play/pause in the centre with 10 s back/forward
  (movies) or previous/next channel (live) either side; thin timeline; icon-only
  actions (subtitles, audio, speed, picture size, full screen, more).
- Info panel under the video: removed labels, hints and empty placeholders; TMDB box
  hidden when TMDB is not set up.

## Screens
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

## 0.10.90
- Settings > Playback: removed the long per-category background-play list. Only the
  Live TV / Movies / Series switches remain and they now apply to every category
  (old per-category choices are ignored).
- Reverted the 0.10.89 change that hid the bottom tab bar while a Live channel plays.

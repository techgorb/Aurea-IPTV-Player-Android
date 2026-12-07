# Aurea IPTV Player 0.19.2

Crash fix found by the automated phone stress test.

- Fixed an app crash ("did not call startForeground") when leaving the player or switching channels just as
  background playback was starting. The background-playback service now always meets Android's foreground rule
  and closes itself cleanly if playback has already stopped.
- Android 12+: background playback can no longer crash the app if Android refuses to start it from the background.

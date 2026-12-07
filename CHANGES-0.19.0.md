# Aurea IPTV Player 0.19.0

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

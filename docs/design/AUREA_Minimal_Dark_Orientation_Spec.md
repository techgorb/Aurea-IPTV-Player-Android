# AUREA — Orientation and Playback Interaction Specification

## 1. VOD portrait

- Keep the 16:9 video surface pinned at the top of the watch screen.
- Overlay controls directly on the video: Back, a small aspect-ratio icon, rotation lock, 10-second rewind, Play/Pause, 10-second forward, and the compact playback progress line.
- Place title, year/genre/runtime/quality, synopsis, My List, Download, Subtitles, Audio, and media facts below the video in a scrollable information area.
- Do not present the portrait VOD experience as a full-screen black player with description hidden behind another screen.

## 2. VOD landscape

- When the device rotates to landscape and rotation is not locked, expand the video surface to full-screen.
- Keep the title lightweight in the top overlay. Keep the three main transport controls visible and secondary tools discreet along the bottom.
- When the user unlocks rotation and returns to portrait, restore the video-at-top/details-below layout without resetting playback position or selected audio/subtitle state.

## 3. Rotation lock

- A small lock/unlock icon remains accessible in the VOD and Live player overlays.
- Lock means hold the current orientation, not force a preferred orientation.
- While locked, orientation changes must not alter the layout. Unlock restores sensor-driven orientation behaviour.
- On exiting playback, the Android implementation should restore the app/device's normal orientation policy.

## 4. Live TV portrait

- Preserve the same player-first composition, but put the category/source dropdown directly beneath the preview instead of VOD synopsis/details.
- Below the dropdown, show search and a vertically scrolling channel list.
- Selecting a channel changes the stream in the top preview and expands the selected row inline.
- The expanded row contains one horizontally scrolling EPG rail. Only the programme rail scrolls horizontally; the outer channel list remains vertical.
- Programme rail items show time, programme name, and a short state such as Now / Up next / Later.

## 5. Live TV landscape

- Orientation change promotes the current channel to an immersive full-screen player.
- Show the list icon in the top-right player controls. Tapping it opens a translucent, blurred left-side drawer.
- The drawer lists only channels from enabled sources/current category. Selecting a channel switches playback and closes the drawer.
- Player controls provide previous channel, Play/Pause, next channel. Aspect ratio, subtitles and audio remain small secondary icons.
- Dismissing the drawer returns to unobstructed full-screen video.

## 6. Native Android implementation notes

- Keep one Media3/ExoPlayer instance in a playback ViewModel/service. Orientation/layout changes must rebind the video surface, not recreate the player or reset its timeline.
- Use a portrait layout composed of a 16:9 PlayerView plus a scrollable metadata container for VOD. Use a match-parent PlayerView and lightweight overlay controls in landscape.
- Keep Live TV channel browsing in a vertical list. Put the EPG schedule inside the selected channel row as a nested horizontal RecyclerView/rail; avoid making the entire channel list horizontal.
- Implement the Live landscape channel drawer as a translucent side panel over the video surface, using the existing enabled-source/category filter state.
- Persist the current media item, current position, play state, selected tracks, aspect ratio, current channel, and expanded guide row in shared playback/UI state so configuration changes do not discard them.
- Rotation lock must temporarily pin the current orientation and restore the app's normal sensor-driven orientation policy when unlocked or when playback exits.
- This prototype does not resolve the previously reported Kotlin preflight failures for Android media-session notification controls, Android Auto browsing/actions, or shared one-shot Auto-next. Those remain separate native regression contracts and require a real Gradle compile/Lint/test run.

# AUREA 0.10.80 — R4.14 Google Cast integration

## Phone player UI

- Added Google's `MediaRouteButton` to the top-right of the shared `UnifiedPlayerChrome`.
- Both `MobilePlayerActivity` and `VlcFallbackActivity` wire the same Cast controller to that button.
- Uses stable Google Play Services Cast framework 22.3.1 and AndroidX MediaRouter 1.8.0. No new player engine or UI framework was added.

## Sender and session continuity

- Added `AureaCastOptionsProvider` and manifest integration.
- Added `AureaCastController` for route discovery, session callbacks, Cast LOAD, play/pause, seek, current position and duration.
- Custom receiver provider data is sent in the Cast LOAD credentials fields; provider secrets are not placed in title/metadata/contentId.
- Added a unique non-secret content ID for each custom LOAD so old Live media status cannot be mistaken for a newly selected channel.
- The sender waits for the receiver to report the newly loaded item in PLAYING state, with a 30-second startup timeout. LOAD acceptance alone is not treated as successful playback.
- The phone stops the current provider request before TV authentication to reduce conflicts with providers limiting one active session. The local player is released after the TV actually starts. If the TV fails to start, AUREA attempts to restore phone playback.
- VOD seek position and Live channel switching are Cast-aware. Ending a Cast session triggers a provider re-resolution and attempts to restore phone playback.

## Receiver

- Added the lightweight CAF Web Receiver in `cast-receiver/`.
- Xtream: the receiver constructs the Live/Movie/Series playback URL on the TV using the credentials supplied in the Cast credentials field.
- M3U: supports direct stream URLs and a limited allowlist of browser-settable headers on the original origin. Unsupported headers are recorded by name only and rejected with an explicit message.
- Stalker/MAG: only the phone-resolved playback URL is handed off. Independent MAG portal authentication/session renewal is not included.
- Uses `setMediaUrlResolver` to keep actual Xtream stream URLs out of Cast media-status broadcasts.
- Credentials are held in receiver memory for active media and are not persisted in localStorage or written to console logs.

## Requirements outside the source ZIP

- Google Cast SDK Developer Console Custom Receiver registration.
- HTTPS hosting for `cast-receiver/index.html`, `receiver.js`, and `receiver.css`.
- The issued receiver Application ID entered into `aurea_cast_receiver_app_id` in `strings.xml`.
- A registered test Cast device.

Until configured, the sender uses Google's Default Media Receiver and allows only safe public/header-free M3U URLs. Xtream independent authentication requires the AUREA Custom Receiver.

## Compatibility boundaries

- Browser CORS and cross-origin redirects can restrict M3U playback.
- Browser-forbidden request headers (Cookie, User-Agent, Referer, Origin, etc.) are not forwarded.
- Stalker/MAG stream URLs may be short-lived or session-bound; the receiver does not perform the native MAG handshake.
- DRM, device-bound access and providers that restrict receiver devices or simultaneous sessions may refuse casting.
- Offline-only files are not supported in this revision.
- This implementation does not transcode media; codec and format support depends on the Cast device.

## Preserved

- Existing native Android UI and player engine paths.
- Minimal Dark theme, Live/VOD layouts, subtitle/audio menus, OpenSubtitles, TMDB, offline download system, background playback and Android Auto source features.
- Version name remains `0.10.80`; versionCode remains `175` because no R4.13.x candidate has produced a verified APK.
- Mandatory compile, unit test, Android Lint and APK assembly gates remain enabled.

# AUREA IPTV Player 0.10.87

## Build fixes (these stopped 0.10.86 from compiling)
- `SourceMediaResolver` was used without an import in MobileLiveActivity,
  MobilePlayerActivity, MobileVodDetailsActivity, PlaybackKeepAliveService and
  VlcFallbackActivity ("Unresolved reference" errors). Imports added.
- `UnifiedPlayerChrome`: `minWidth/minHeight` do not exist on MediaRouteButton
  (it is a View, not a TextView). Changed to `minimumWidth/minimumHeight`.
- The whole app source was type-checked with the Kotlin 2.2.21 compiler against
  API-accurate stubs of every library: 0 errors.

## Xtream playback (based on the TiviMate captures)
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

## Subtitles / TMDB
- OpenSubtitles search now pre-fills a cleaned title ("EN - Title Extended (2005)"
  becomes "Title" + year 2005), sends the year, and uses your device language plus
  English by default (the VLC player was hard-coded to English).
- TMDB: when the provider supplies a TMDB/IMDb ID that matches, the 8-24 title
  searches are skipped (1 request instead of up to ~30); fewer detail fetches.
  Both the v3 API key and the v4 "API Read Access Token" are accepted.

## Build script
- New one-click `BUILD-APK.bat`: downloads Java 17 + Android SDK if missing,
  accepts licences, writes local.properties, builds from a short virtual drive
  path, copies `AUREA-IPTV.apk` beside the script, optional USB install.
- Old historical notes and scripts moved to docs/history.

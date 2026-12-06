# AUREA 0.10.81 - R4.15 changes

## Xtream VOD 404 repair

- On a provider HTTP 404, the common Xtream resolver queries `player_api.php`
  for `server_info`, then queries `get_vod_info` or `get_series_info`.
- A validated provider `direct_source` is preferred when supplied. Otherwise,
  the route uses the provider-confirmed stream ID/extension and the advertised
  media hostname, protocol, port and path prefix.
- HTTPS-to-HTTP downgrade, non-HTTP schemes, URI user-info and invalid hosts
  are rejected unless the existing source security policy explicitly permits
  HTTP where applicable.
- Playback and download recovery compare the complete URL and retry only when
  the provider has returned a different media location. No made-up extension
  cycling is introduced.

## Google Cast VOD handoff

- Adds a Cast picker and action on the Movie information screen.
- The custom receiver authenticates to Xtream from the TV and fetches provider
  media details itself. The real provider URL stays in receiver memory behind
  a synthetic Cast media identifier; credentials stay in the Cast LOAD
  credentials field and out of metadata/diagnostics.
- In-player handoff pauses/stops the phone's provider request, loads the TV,
  and releases local playback resources only after remote PLAYING confirmation.
  The failure path restores the previous phone position and play state.
- Verified M3U/Xtream companion sources use the same TV-side credential flow.
- Offline single files and progressive Media3-cache files are served through a
  random-token, short-lived LAN HTTP endpoint with HEAD/GET and byte ranges.
  The endpoint stops with the Cast session.

## Explicit limitations

- Browser-based Xtream login on the TV depends on the provider permitting CORS
  for the hosted receiver origin.
- Segmented offline HLS/DASH/SmoothStreaming cache casting is not implemented.
- There is no transcoding; codec/container compatibility depends on the display.
- Stalker/MAG independent TV-side authentication is not implemented.
- The receiver Application ID and HTTPS hosting require the user's Google Cast
  Developer Console project and are intentionally not fabricated in source.

Version name changed from 0.10.80 to 0.10.81; versionCode incremented from 175
 to 176. Existing Android build gates and the 12-stage Windows build remain.

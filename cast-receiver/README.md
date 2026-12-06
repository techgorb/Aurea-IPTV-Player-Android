# AUREA Google Cast receiver

This folder contains the lightweight Custom Web Receiver used by AUREA's authenticated Cast mode. It runs on the selected Chromecast / Google Cast receiver; it is **not** a WebView embedded in the Android phone app.

## What is included

- The Android sender adds the Cast route button to the top-right of the shared phone player chrome. The same button is used by both phone playback paths.
- The sender transfers provider configuration in the Cast `LOAD` credentials fields only when the registered AUREA receiver is selected. Credentials are not placed in the media title, metadata, content ID, stream URL sent as media status, or diagnostic log.
- The sender waits for the receiver's new media item to report `PLAYING` before it releases the phone's provider connection. It has a bounded startup timeout and restores phone playback if the receiver does not start.
- After a successful handoff the receiver plays independently. The phone is no longer needed for the active TV stream, subject to the provider and stream limitations below.

## Required one-time Google setup

A custom receiver needs its own Google Cast Application ID and an HTTPS-hosted receiver page. The app ID cannot be generated inside the source project.

1. Sign in to the [Google Cast SDK Developer Console](https://cast.google.com/publish/) using the Google account that owns the Cast project.
2. Register a **Custom Receiver** and register the Chromecast device used for testing.
3. Host this entire `cast-receiver/` folder at a stable HTTPS URL. The registered receiver URL must point to `index.html`; keep `receiver.js` and `receiver.css` beside it.
4. Copy the Application ID issued by Google into `app/src/main/res/values/strings.xml`, replacing the empty `aurea_cast_receiver_app_id` value.
5. Rebuild and install AUREA. Once configured, the sender selects this receiver app when a Cast device is chosen.

The code package includes the receiver files and integration, but cannot register the user's Cast project or publish the receiver site. Until the one-time setup is completed, the app uses Google's Default Media Receiver.

## Playback modes and provider compatibility

### Xtream — independent TV login

The phone transfers the configured server address, username, password, content type and selected catalogue identifiers in the Cast LOAD credentials field. The receiver performs the Xtream API login on the TV, checks account authorization, reads `server_info` to resolve the streaming hostname/protocol/port, then reads `get_vod_info` or `get_series_info` to obtain the authoritative stream ID, container extension and (when supplied) provider `direct_source` URL. A `direct_source` URL is preferred because some panels use custom CDN paths that cannot be reconstructed from a conventional Xtream route. The TV builds and requests the media URL itself. It does not reuse the phone's active media URL or require the phone's internet connection after TV playback starts. The TV uses its own internet connection and public IP address. Some providers use proprietary routes, require browser CORS access, enforce account/IP/session limits, or require extra headers/licensing checks and may reject the receiver.

### M3U — direct stream on the TV

The receiver uses the selected item URL. It can apply a limited set of headers (`Authorization`, `X-API-Key`, `X-Auth-Token`, `X-Playback-Token`, `X-IPTV-Token`) to requests for the original stream origin only. The stream server must permit the Cast receiver's browser-origin requests and CORS, including preflight where custom headers are used.

Headers such as `Cookie`, `User-Agent`, `Referer`, `Origin` and other browser-restricted headers cannot be reproduced reliably by this Web Receiver. The receiver reports these requirements instead of silently dropping them. M3U URLs that look credential-bearing are not sent to Google's Default Media Receiver.

### Stalker / MAG — limited resolved-URL mode only

This revision sends the already-resolved stream URL from the phone to the AUREA receiver. It does **not** yet perform an independent MAG portal handshake on the TV using the configured MAC identity, portal cookies and bearer-token renewal. A resolved stream may continue after the phone leaves if the provider URL is independently usable, but a short-lived or session-bound URL may stop when it expires. A fully independent Stalker implementation needs a provider-supported receiver API or a provider-authorized native Android TV receiver that can perform the permitted MAG handshake.

### Google Default Media Receiver

When no custom receiver ID is configured, the app falls back to Google's Default Media Receiver. This mode is restricted to public, header-free M3U streams with HTTP(S) URLs that pass the credential-safety checks. It cannot receive AUREA's provider credentials or run provider-specific authentication. Xtream and Stalker casting require the registered AUREA receiver.

### Not supported by this receiver build

- Casting segmented HLS/DASH/SmoothStreaming offline-cache records. Single-file downloads and progressive cache records are supported through the temporary LAN bridge; segmented cache item/segment mapping is not included.
- DRM or hardware/device-bound streams that require a provider-approved receiver or licensing flow.
- M3U streams requiring browser-restricted headers, cross-origin credential forwarding, or a CDN that rejects Cast receiver CORS requests.
- Guaranteed independent Stalker/MAG re-authentication and session renewal.
- Guaranteed support for every codec, Cast device generation, IPTV portal, or provider connection-limit policy.

## Continuity and session ownership

- The phone captures the current VOD position or Live channel.
- Before the TV performs its provider request, AUREA stops the phone's active provider request. This helps with providers that allow only one active session.
- The TV must report the new media item as actively playing before AUREA marks the handoff successful and releases the phone player resources.
- VOD starts at the saved position. Live starts at the live edge. Live channel changes and VOD seek controls are sent to the receiver.
- When the Cast session ends, AUREA resolves the provider URL again and attempts to restore phone playback at the last reported VOD position.
- Cast discovery initially requires the phone and receiver to be reachable on the same local network. After the handoff, independent Xtream and supported M3U receiver playback no longer requires the phone to remain on that network.

## Security notes

- Provider handoff credentials are sent only to the Cast receiver app selected by the user, using the Cast LOAD credentials fields.
- The receiver keeps the active payload in memory; it does not write credentials to `localStorage` or log them.
- Xtream authentication and URL resolution run on the receiver, and the real playback URL is hidden from Cast media-status broadcasts using `setMediaUrlResolver`.
- M3U headers are restricted to an allowlist and the original origin; header names that cannot be forwarded are reported without exposing their values.
- Never add passwords, MAC identities, portal tokens, signed URLs or cookies to metadata, titles, content IDs, receiver URLs, screenshots or diagnostics.

## Hosting and testing checklist

1. Publish the receiver over HTTPS and configure its Google Cast Application ID in the app.
2. Keep the phone's Proton VPN local-network access enabled and keep AUREA excluded from the phone VPN, as configured on the user's device.
3. Connect phone and Cast device to the same local network for discovery and initial handoff.
4. Test a public M3U first, then an Xtream provider with permission to use an independent receiver.
5. Verify the TV remains playing after the phone Wi-Fi is disabled and after the phone leaves the LAN. Test both a Live channel and a VOD title.
6. Test a one-active-session provider, expired URL behaviour, VOD position restore, receiver errors, and the phone fallback path.
7. Test Stalker separately and treat its independent TV login as unsupported until the native MAG receiver flow is implemented and provider-authorized.

## VOD handoff behaviour

- From the VOD information page, Cast sends the selected item to the chosen display.
- For Xtream, the TV receiver performs the provider API login, reads `server_info`, then looks up the movie/episode details before requesting the media URL. Provider credentials are carried in the Cast LOAD credentials field, not media metadata, and the final URL is kept in receiver memory rather than Cast status.
- From the phone player, AUREA pauses its local playback and stops its active request before the TV makes its own provider request (to accommodate providers that limit concurrent sessions). The phone releases its player only after the receiver reports PLAYING. If the TV does not start, AUREA restores the phone at the previous position.
- Completed single-file downloads and progressive Media3-cache downloads are served from a short-lived, random-token LAN HTTP endpoint. The endpoint supports byte ranges and is stopped when the Cast session ends. The phone and display must be on the same reachable LAN; VPN/LAN isolation can prevent access.
- Segmented HLS/DASH/SmoothStreaming offline-cache casting is not supported by this revision. The receiver does not transcode files; the display must support the downloaded container and codecs.

## Provider and Google receiver requirements

Xtream TV-side login requires a registered AUREA Custom Web Receiver and a non-empty Application ID in `app/src/main/res/values/strings.xml` (`aurea_cast_receiver_app_id`). Register the receiver in the Google Cast SDK Developer Console, host this folder at a stable HTTPS URL, and set the registered receiver URL to `index.html`. The included project cannot invent or register your Google Application ID.

The TV receiver uses browser `fetch()` to contact the Xtream API. Some provider panels do not allow cross-origin browser requests (CORS); those providers may refuse TV-side authentication even though AUREA can authenticate from Android. In that case, the provider must permit the Cast receiver origin or supply a compatible receiver API. Do not paste provider credentials into a public website or diagnostic log.

Stalker/MAG independent TV-side portal authentication is not implemented here; Stalker playback still uses the phone-resolved stream URL.

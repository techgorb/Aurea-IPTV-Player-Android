# AUREA IPTV Player 0.10.85 — reference capture compatibility audit

## Scope

This audit compares the three user-supplied TiviMate captures (Xtream, the capture labelled M3U, and Stalker) with the AUREA source. The raw captures contain private account/provider information and are deliberately not included in this report or source archive. Hostnames, credentials, tokens, MAC addresses, portal signatures and full URLs are omitted.

The packet files were inspected using a local TCP stream/header reassembly pass. This is a sanitized HTTP-level review of the supplied packets, not a claim that Wireshark/tshark was available or that a complete media transfer was captured.

## Xtream capture

Observed request behaviour:

- The API is called through `player_api.php` using `TiviMate/5.3.3 (Android 15)`.
- The captured actions include Live categories/items, VOD categories/items, Series categories/items, VOD detail lookup (`get_vod_info`) and XMLTV retrieval.
- API requests advertise gzip-compatible responses; media requests use `Accept-Encoding: identity`.
- The movie is first requested through the provider's `/movie/...` route. The provider responds with HTTP 302 to a different media host and a `/live/...` media route.
- The final media response is `video/x-matroska`; the capture shows very large objects and subsequent HTTP 206 requests with byte ranges and `Content-Range` values.
- The media requests carry `Icy-MetaData: 1` and the same TiviMate user-agent.

The captured VOD objects are approximately 6.39 GB in one flow and approximately 5.51 GB in another. The PCAP ends while media is still flowing; it does not prove that either entire file completed or that the capture itself is a completed download.

## Capture labelled M3U

Despite its filename, the visible captured requests are Xtream API requests to `player_api.php`, followed by `/movie/...` media requests and redirects to a separate `/live/...` media host. This capture does **not** show a clear direct `get.php` playlist-fetch operation. It therefore demonstrates that the source labelled M3U was using an Xtream-compatible account/API path in the observed TiviMate session; it is not proof that all M3U providers expose an Xtream API.

Observed media behaviour matches the Xtream capture:

- TiviMate 5.3.3 / Android 15 request identity.
- `Icy-MetaData: 1` and `Accept-Encoding: identity` on media requests.
- Provider movie URL redirects to a separate media host.
- Matroska responses, large declared file lengths (about 8.05 GB and 5.51 GB) and valid 206 range responses.

AUREA therefore now uses the companion API only when the `get.php` credentials actually authenticate and the required catalogue completes. If the optional API is unsupported, times out, or yields an incomplete catalogue, AUREA discards the staged API rows and imports the original M3U playlist instead. Existing direct, signed M3U media URLs remain authoritative and are not rewritten through Xtream.

## Stalker capture

The separate Stalker trace shows portal handshake/profile negotiation, catalogue calls, `get_ordered_list`, provider-issued `create_link` requests and guide-related requests. Its portal authentication and issued playback links are distinct from Xtream's HTTP media URL scheme.

The user reports Stalker is already working in AUREA. This candidate does not change `StalkerProvider` production behaviour or the Stalker request path. Existing captured-wire, catalogue, search, paging and long-series fixture tests were rerun as regression checks.

## Changes made for this candidate

### M3U and optional Xtream companion

- A credentialed remote `get.php` source can probe the matching `player_api.php` API without changing its saved source type from M3U.
- If the optional API is rejected or times out, the direct playlist path is used.
- If API authentication succeeds but the catalogue scan is incomplete, all staged API rows are aborted and a fresh staging session imports the direct playlist. The two result sets are never mixed.
- The companion capability is enabled only after a complete successful API catalogue commit and cleared after playlist fallback.
- An existing M3U item URL remains the authoritative playback/download URL. The API is used for API-only rows only when no direct playlist URL exists.

### Xtream-compatible API and media requests

- API categories, Live, Movies, Series, VOD details, episode details, `server_info`, `direct_source`, host/protocol/port and encoded media path handling remain in place.
- The TiviMate-derived media request identity is now used as the default for Xtream-backed VOD downloads: `TiviMate/5.3.3 (Android 15)`.
- Xtream-backed VOD downloads add `Icy-MetaData: 1` when the source has not explicitly supplied that header. An explicit source value is preserved.
- `Accept-Encoding: identity` remains mandatory for byte-accurate progressive download and range handling.
- An explicit per-source download user-agent or Match Player option still overrides the default; an explicit playlist/provider user-agent is retained when no override is selected.

### VOD transfer and resume

- The transfer is started from the original provider media URL; AUREA follows the provider-to-CDN redirect itself instead of storing and reusing a potentially short-lived inspection URL.
- Redirects are bounded, loop-checked and subject to HTTPS downgrade policy.
- Across a host change, safe media transport headers (selected User-Agent, identity encoding, ICY metadata, Range and If-Range) are retained; credentials, cookies, Origin and Referer are not forwarded.
- Matroska responses are saved with an MKV extension.
- HTTP 206 responses are accepted only when `Content-Range` start/end/total and returned body size agree with the requested resume window.
- When no stable entity validator is available, the resume policy uses a 64 KiB overlap and verifies the bytes before appending.
- The existing 20 GiB safety ceiling and complete-file size checks remain active.
- Xtream 404 recovery does not retry the same media URL. It performs one authoritative VOD/episode detail refresh and only retries if the provider-issued media URL changes; the selected request identity and headers are restored after the URL rebuild.

## Compatibility boundary

This is broader compatibility for the M3U, Xtream-compatible and Stalker/MAG protocol families. It is not universal support for arbitrary proprietary APIs, custom DRM, IP/device binding, or non-standard panel forks. A direct M3U provider does not need an Xtream API. The optional companion is a capability, not a requirement.

The captures show representative successful request formats. They do not prove all providers implement the same dialect, that a complete VOD file was transferred, or that AUREA has passed live account/device testing.

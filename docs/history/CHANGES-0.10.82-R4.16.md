# AUREA 0.10.82 — R4.16 multi-source reliability

**Version name:** 0.10.82  
**Version code:** 177  
**Base:** R4.15 Xtream and VOD Cast source

## 1. Shared source routing

Added/expanded `SourceMediaResolver` as the common URL-resolution entry point for
M3U, Xtream and Stalker/MAG. Foreground player, catalogue, VOD, Live TV, background
playback and recovery paths are routed through this source-aware resolver.

A direct M3U item URL is authoritative. It is not replaced by a URL reconstructed
from an optional Xtream companion API. The verified companion API is used only for
M3U catalogue rows that have no direct media URL. This specifically prevents an
M3U correction from silently changing the transport of ordinary playlist entries.

## 2. Xtream server and VOD resolution

- Parse `server_info` to resolve the media hostname, advertised protocol, HTTP port
  or HTTPS port, and reverse-proxy path prefix.
- Resolve movies through `get_vod_info` and series episodes through `get_series_info`.
- Prefer a validated `direct_source` when supplied by the provider; otherwise build
  the conventional route from provider stream ID and extension.
- Keep provider stream ID separate from local database identity.
- Playback and download refresh use the same media-location data.
- On 401/403/404, refresh once and retry only if the full URL or effective provider
  media headers changed.

## 3. M3U request compatibility

- Preserve exact playlist URLs, signed queries and supported per-item/source header
  suffixes.
- Preserve URL-embedded HTTP Basic credentials by converting user-info to an
  initial-origin Authorization header and removing user-info from the URL.
- Force user-info-bearing streams onto the header-aware playback path; the limited
  LibVLC request path is not used where it cannot apply cross-origin credential rules.

## 4. Stalker/MAG compatibility

- Add MAG-compatible User-Agent and X-User-Agent defaults to provider-issued live
  and VOD media URLs, with explicit media/header values taking precedence.
- Keep portal authentication separate from CDN media requests.
- Download worker now performs one fresh Stalker portal/session/link resolution
  after a VOD media URL returns HTTP 401, 403 or 404.
- A retry is issued only when the URL or request headers change.

## 5. Redirect and segmented-download policy

- Playback Media3 requests use an OkHttp application interceptor with explicit
  redirect hop limits, loop detection, origin-aware header filtering and HTTPS
  downgrade policy.
- Same-origin requests retain request headers. Cross-origin requests retain safe
  transport headers (User-Agent, X-User-Agent, Accept, Accept-Language,
  Accept-Encoding, Icy-MetaData, Range and If-Range) and strip Authorization,
  cookies, Origin, Referer and other source-specific credentials.
- Segmented downloads now also preserve User-Agent and X-User-Agent on unrelated
  CDN origins; the previous filter accidentally dropped User-Agent on those hops.
- Progressive and segmented downloads retain the existing storage budget, partial
  preservation, verified range overlap, pause/resume/cancel and offline-cache paths.

## 6. Windows and CI regression gates

- Added `tests/check-0.10.82-provider-routing.py` (36 source-routing assertions).
- Added `tests/check-0.10.82-provider-routing.ps1`, run in Windows build stage [7/12].
- Added JVM Basic-auth policy test and runner, wired into CI and Windows preflight
  presence/source-contract checks.
- Updated stale R4.15 Xtream and previous download-redirect assertions to verify the
  R4.16 shared resolver and current cross-origin header policy.
- Preserved all 12 build stages and mandatory Kotlin compile, unit-test, Android
  Lint and APK assembly gates.

## Scope and limitations

The project currently has three native source types: M3U, Xtream and Stalker/MAG.
R4.16 improves common protocol variants, but cannot guarantee every proprietary
provider extension, custom reverse proxy, DRM scheme, unusual header requirement or
provider account policy. Real provider/device verification is still required.

Google Cast still requires a user-registered Custom Receiver Application ID and
stable HTTPS hosting. The receiver depends on provider-side CORS/API reachability.
Offline segmented HLS/DASH/SmoothStreaming casting is not supported here.

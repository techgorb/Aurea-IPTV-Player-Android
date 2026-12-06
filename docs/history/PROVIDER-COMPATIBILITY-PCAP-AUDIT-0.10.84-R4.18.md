# AUREA IPTV Player 0.10.84 — R4.18 provider compatibility and TiviMate-reference audit

## Purpose and scope

This audit checks the three provider families represented by AUREA's current `SourceType` enum: `M3U`, `XTREAM`, and `STALKER`. The design goal is protocol-family compatibility across different providers, panels, hostnames, URLs and response dialects—not a special case for one subscriber account.

AUREA does not currently implement a generic plug-in for arbitrary proprietary IPTV APIs. A provider must speak one of the supported protocol families or publish a compatible M3U playlist. A provider branding itself as an Xtream, XUI, Ministra or Stalker panel is not, by name alone, proof that every custom fork follows the same wire format.

## TiviMate evidence recovered

The original raw PCAP/PCAPNG binary was not present in the currently accessible project files. The audit therefore uses the preserved, sanitized packet-level findings and the request-profile regression fixtures from the previous work. It does not claim a fresh raw-packet replay.

Two captured request flows must be kept distinct:

1. **TiviMate provider/API and media request profile.** The preserved request-profile finding records `TiviMate/5.3.3 (Android 15)`. AUREA uses that identity for the supported API/M3U compatibility profile. Media requests add `Accept-Encoding: identity` and `Icy-MetaData: 1`; API compression remains under OkHttp negotiation.
2. **External movie-download flow.** The separate movie-download capture shows an initial Xtream-style provider media URL returning HTTP 302 to a different CDN host, followed by a direct request to that CDN using `paprika/1.0 (Build/7.4.2)` and `Accept-Encoding: identity`. The CDN response declared `video/x-matroska` and 2,995,552,952 bytes. The capture ended after roughly 182.6 MB of media payload, did not show a Range request, and therefore proves neither a completed file nor byte-range resumability. This Paprika identity is a default for AUREA-owned Xtream/API downloads only; it is not forced on normal playback, direct M3U URLs, or Stalker sources. Source/playlist and explicit per-source download profiles take precedence.

For cross-origin redirects, AUREA strips cookies, authorization, origin and referrer material. It retains only safe transport headers such as the selected User-Agent, identity encoding, ICY metadata and applicable Range controls. HTTPS downgrade approval remains explicit. These policies are covered by the PCAP-derived source contracts; they are not a claim that every CDN accepts the same headers.

## Provider compatibility matrix

| Source family | Expected provider protocol | Catalogue and playback paths checked | Compatibility limits |
|---|---|---|---|
| M3U / M3U Plus | Extended M3U playlist, commonly `.m3u`, `.m3u8`, or `get.php` exports; optional `username`, `password`, `output`, signed query values and `|Header=value` suffixes | Streaming playlist parse; `#EXTINF` attributes; `tvg-*`; `group-title`, `group`, `category`; URL user-info to initial-origin Basic auth; authenticated export variants; redirect-aware playlist loading; direct media URL playback; per-entry headers; Live/Movie/Series classification; progressive and adaptive media | Plain M3U has no universal remote category, search, season or episode API. Classification is heuristic when provider metadata and recognizable routes are missing. A playlist URL remains authoritative; it is not reconstructed through an optional Xtream companion API. A provider-specific token or header format not represented in the playlist may still need a dedicated compatibility adapter. |
| Xtream Codes-compatible API | `player_api.php` credential authentication and actions such as live/VOD/series categories and lists, `get_vod_info`, and `get_series_info` | API host and media-server host may differ; `server_info` host/protocol/port and reverse-proxy prefixes; provider `direct_source`; authoritative movie/episode stream IDs and container extensions; encoded path segments; `/live/`, `/movie/`, `/series/`; M3U companion API only after verified catalogue success; redirect and CDN handling; one-shot 404 refresh | Xtream APIs are de-facto compatible, not a formal guarantee across all forks. Nonstandard action names, auth schemes, JSON envelopes, server-info fields, DRM, IP/device restrictions or mandatory custom headers can differ. When a provider supplies neither a usable media `server_info` endpoint nor `direct_source`, AUREA's conventional URL fallback may not match that panel's proprietary route. |
| Stalker / MAG / Ministra | MAG/STB portal handshake, profile, session token, MAC/cookie identity, `itv` channel calls and VOD/series module calls such as `get_ordered_list` and `create_link` | Portal endpoint candidates (`portal.php`, `server/load.php`, common `stalker_portal` and `/c/` forms); handshake and profile acceptance; shared token/session; Live genres/channels; VOD categories and module variants (`vod`, `movie`, `series`); mixed Movie/Series pages; all-category fallback; paging and duplicate-page detection; category memberships; series/season/episode paging; search; media-link creation and refreshed sessions | Stalker deployments vary considerably. The portal path candidates, MAG model identity, cookie/token behaviour, module names and `create_link` dialects are not universal. A portal that requires a proprietary device identity, custom handshake, unsupported module or DRM may require an additional adapter. An authenticated handshake does not prove that a provider will allow the resulting media URL to play. |

## R4.18 code-level changes in this audit

### M3U

- Explicit `/live/`, `/tv/` and `/channel(s)/` media routes now take precedence over file-extension and positive-duration heuristics. This fixes Live channel entries delivered as `.mp4` or `.mkv` and Live entries carrying a nonzero `#EXTINF` duration.
- Explicit `/movie/` and `/series/` routes and explicit media-type metadata remain stronger than the generic route fallback.
- Direct M3U stream URLs, signed query parameters and per-entry headers remain authoritative.

### Xtream

- A provider 404 refresh uses the verified native/companion Xtream capability and the authoritative VOD/episode detail endpoint.
- The refreshed movie/episode ID, `container_extension` and `direct_source` are selected from the provider response's first nonblank supported fields. Blank `movie_data` values do not block fallback to populated `info` values.
- Playback and download retry only when the refreshed authoritative media URL actually changes. A header-only change cannot cause a deterministic Xtream 404 to be retried against the same URL.
- A deterministic HTTP 404 is excluded from WorkManager's transient retry policy. A refreshed extension is persisted and read back before a download retry.

### Stalker

- A rejected session is discarded through the shared `SourceMediaResolver` before a new portal handshake/profile and playback URL are obtained.
- Download recovery permits a retry when a new `create_link` URL is returned or when the same URL comes with rotated MAG authorization headers. It rejects a blank link or unchanged URL-and-header pair.
- The stage-7 regression assertion now checks the actual owner of session invalidation (`SourceMediaResolver`) instead of demanding that `PlaybackRecoveryManager` call `StalkerProvider.forget` directly.

### Shared recovery and diagnostics

- `ProviderRefreshRetryPolicy` makes the distinct Xtream and Stalker retry conditions executable and independently testable.
- Download diagnostics report whether the URL and headers changed while keeping provider URLs, credentials and tokens redacted.
- Existing M3U direct URLs are not rewritten by Xtream recovery merely because a verified companion API exists.

## Validation evidence completed

The following are source-level or isolated fixture checks, not proof of live-provider compatibility:

- 37/37 cross-source routing contracts.
- 17/17 provider-refresh recovery contracts and 8/8 pure Kotlin retry-policy cases.
- 13/13 source-import retention and Xtream detail-fallback contracts.
- 15/15 Xtream media-location recovery contracts.
- 24/24 TiviMate-derived request-profile and internal-download flow contracts, plus 23/23 offline-download protocol/preflight checks.
- Kotlin native-core and streamed M3U parser tests, including `/live/*.mp4`, `/live/*.mkv` and positive-duration Live cases.
- M3U URL normalizer, playlist URL, Basic-auth and get.php export-variant fixtures.
- Stalker captured-wire, route compatibility, VOD classification/paging, long-series episode paging, global search, secondary-category membership and repository-index fixtures were exercised in focused runners. The captured-wire runner passed in this audit; separate earlier focused runs passed the relevant catalog/VOD/paging/search suites.
- Build-gate completeness: 130 CI-local Python/shell references resolved; Windows script encoding audit: 35/35 ASCII-only; Gradle configuration audit aligned to version 0.10.84 / code 179; general and mobile source audits passed.

## Not verified / compatibility boundaries

- The raw PCAP binary was not available for a fresh Wireshark/tshark replay in this run. Findings above are based on preserved sanitized PCAP analysis and contract fixtures.
- The Stalker all-only combined Kotlin runner exceeded the execution limit in this environment. That one aggregate runner is not counted as a pass; the captured-wire, category, VOD, route, paging, search and repository-index components have separate focused fixture coverage.
- Full top-level Python regression sweep did not complete within the hosted execution window. Only individually completed checks are counted above.
- PowerShell 5.1/7 could not be executed in this environment. Windows scripts received source/encoding and contract checks; the 12-stage `.bat` has not been executed here.
- `ANDROID_HOME` and `ANDROID_SDK_ROOT` are unset. Gradle 8.11.1 is not cached here and earlier wrapper attempts could not resolve `services.gradle.org`. Therefore Android Kotlin type compilation, Android unit-test Gradle tasks, official Android Lint, APK assembly/signing, and device installation were not completed.
- No live IPTV account was contacted from this environment. Real provider authentication, category import, playback, download, CDN redirects, Stalker device authorization, series seasons and long-running playback still require testing against multiple independent provider implementations and target devices.

## Compatibility conclusion

R4.18 contains separate, protocol-aware implementations and isolated coverage for the three supported source families. It is broader than the single provider used to report the original failures, but it should be described as **M3U / Xtream-compatible / Stalker-MAG source support**, not universal IPTV-provider support. A provider that implements a nonstandard dialect, DRM or custom device restrictions may still need a dedicated adapter. Do not mark the release fully verified until the Windows 12-stage build, Android compile/Lint/APK gates and real-provider/device matrix pass.

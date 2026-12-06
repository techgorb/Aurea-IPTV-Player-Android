# AUREA IPTV Player 0.10.84 — R4.18 changes

## Source compatibility and protocol references

- Audited each supported source family independently: M3U, Xtream Codes-compatible API and Stalker/MAG.
- Added `PROVIDER-COMPATIBILITY-PCAP-AUDIT-0.10.84-R4.18.md` with the supported dialects, captured TiviMate request observations, compatibility boundaries and validation evidence.
- Kept the captured TiviMate API request profile separate from the Paprika-compatible external Xtream download profile. Neither profile is forced on unrelated source types.

## M3U classification

- Explicit `/live/`, `/tv/` and `/channel(s)/` path classification now occurs before extension and duration heuristics. Live URLs ending in `.mp4` or `.mkv`, including nonzero EXTINF duration cases, remain Live.
- Preserved explicit `/movie/` and `/series/` precedence, explicit playlist media-type metadata, signed URLs, Basic auth, pipe headers and direct playlist media URLs.

## Xtream recovery

- Added a shared, independently testable `ProviderRefreshRetryPolicy`.
- After provider 401/403/404, native Xtream and verified M3U-companion VOD rows fetch authoritative `get_vod_info` or `get_series_info` data once per recovery window.
- Xtream playback/download retries only when provider detail resolution yields a different media URL. Header-only differences cannot cause a deterministic 404 retry.
- Preserved provider stream IDs and extensions as transport locators; stable local item identities remain unchanged.
- Deterministic HTTP 404 remains excluded from WorkManager transient retries. Changed extensions are persisted and verified before download retry.

## Stalker recovery

- Confirmed that 401/403 session invalidation is owned by `SourceMediaResolver`, which discards the shared portal session before authenticating and resolving a fresh Live/VOD link.
- Download recovery permits either a new provider link or changed MAG authorization headers, while rejecting blank links and unchanged URL/header pairs.
- Corrected stage-7 regression checks to follow the actual shared resolver/session ownership rather than requiring a direct call in the playback recovery manager.

## Regression and test maintenance

- Added 17 provider-refresh source contracts, 8 retry-policy Kotlin test cases and a Windows PowerShell contract.
- Updated source-routing, PCAP-download, offline-download and Windows release-gate assertions to enforce the stricter provider-specific rules.
- Updated stale tests to reflect the shared M3U/Xtream resolver and current multi-format Live handoff implementation.
- Updated release identity and preflight guards to version 0.10.84 / code 179.

No Android build or APK is claimed as complete in this candidate; see the validation report.

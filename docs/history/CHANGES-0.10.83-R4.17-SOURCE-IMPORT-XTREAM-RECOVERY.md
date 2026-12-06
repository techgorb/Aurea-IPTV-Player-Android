# AUREA IPTV Player 0.10.83 — R4.17 source-import and Xtream recovery

## Purpose

This candidate addresses two separate problems reported across the 4.9.3 and 4.13.2 builds:

1. The source-add flow could show initial Live/Movies/Series counts, then fail during a later catalogue/import phase for M3U, Xtream and Stalker.
2. Xtream VOD playback could reach the player but fail with HTTP 404. The supplied older logs show the failure before decoder initialization, so this is a media URL/provider endpoint problem, not evidence of a codec failure.

## Changes in R4.17

### Source save and catalogue import are separate operations

- A newly entered source is saved before its catalogue is imported.
- If catalogue import fails, the new connection is no longer deleted as a side effect of the import failure.
- The source is added to the browser's selected-source set, including when an explicit source filter already existed. Existing sources that the user intentionally disabled are not enabled.
- The Add Source screen identifies the failed phase and offers **Retry catalogue import** without requiring credentials to be entered again.
- If an existing source is edited and its refresh fails, the old connection settings are restored.
- Catalogue scan start/completion/failure events are recorded in the app's existing diagnostics pipeline. URLs and credential-like values are sanitized before diagnostics are written.

### Xtream VOD detail fallback

- Movie IDs, extensions and direct-source fields now use the first nonblank provider value rather than the first non-null field. A blank `movie_data` field no longer prevents a populated `info` field from being used.
- Series episode detail resolution now also checks nested `episode.info` values.
- R4.16's Xtream media-server endpoint resolution remains included: provider `server_info`, separate media host/protocol/port, and provider `direct_source` are considered before the conventional `/movie/` or `/series/` route is constructed.
- M3U direct stream URLs remain authoritative and are not rewritten through the Xtream resolver. Stalker continues to use its provider-specific session and media URL resolver.

## Important diagnostic boundary

The previously supplied `Log.txt` contains playback diagnostics, not the Add Source/catalogue exception that appeared after the counts in 4.13.2. Therefore, R4.17 prevents a catalogue failure from destroying the saved source and adds phase-specific sanitized diagnostics, but the exact underlying provider/catalogue exception has not yet been confirmed from a phone log. If the catalogue still fails, the new diagnostic phase will identify whether it stopped during save, scan, Stalker VOD discovery, counts or source activation.

Likewise, the old Xtream HTTP 404 logs are from earlier app versions, not this R4.17 candidate. The resolver improvements are source-tested, but the user's particular provider route must still be verified on the newly built `0.10.83 (178)` app. Providers can use different media hosts, reverse-proxy paths, direct-source URLs, authentication and stream-ID conventions.

## Compatibility and preserved behavior

- Application ID remains `com.techgorb.iptvplayer.native`, so this is intended as an in-place update.
- Source protocol types remain M3U, Xtream and Stalker.
- M3U direct URLs and request headers are preserved.
- Stalker session refresh and MAG-compatible media request paths are preserved.
- The existing VLC/Media3 playback recovery, download, subtitle, Cast and other application features are carried forward from R4.16.
- No user profiles or parental controls have been added.

## Candidate identity

- Version name: `0.10.83`
- Version code: `178`
- Android application ID: `com.techgorb.iptvplayer.native`

# AUREA IPTV Player 0.10.85 — R4.19.1

**Application:** `com.techgorb.iptvplayer.native`  
**Version:** `0.10.85`  
**Version code:** `180`  
**Base:** R4.19 reference capture / M3U / Xtream / VOD work

## Critical correction from R4.19

R4.19 had introduced an unsafe downgrade: when a credentialed `get.php` source's matching Xtream API could not authenticate or complete its catalogue scan, the app could silently retry by importing the entire M3U playlist. This contradicted the existing selected-catalogue release requirement and could replace the user's intended Xtream catalogue with an unrelated/full playlist import. The Stage 7 preflight correctly caught this regression.

R4.19.1 restores the fail-closed contract:

1. Parse a credential-bearing `get.php` URL into its matching Xtream API companion while keeping the saved connection type as M3U.
2. Authenticate the companion API before importing catalogue data.
3. Use the selected Xtream API catalogue path (Live, Movies and Series); never downgrade that credentialed source to the full raw M3U playlist.
4. If authentication times out/fails, a selected catalogue module is incomplete, or the catalogue yields no playable content, abort the staging scan. The previous committed media rows and verified per-source API capability remain untouched.
5. Publish the updated per-source API capability only after the staged catalogue has committed successfully.
6. Continue to import plain/local or direct M3U sources without a credentialed `get.php` companion through the normal playlist path. Direct signed M3U item URLs remain authoritative.
7. Preserve the failed first-import source entry and its retry action; failed edits still restore the prior source settings.

## Regression test maintenance

- The 0.10.85 PCAP/VOD PowerShell gate now asserts fail-closed `get.php` behaviour and reports its actual 14-check count.
- The historical Minimal Dark UI contract now checks the current failed-first-import retry behaviour rather than requiring a newly saved source to be deleted.
- The external-media handoff and older v2.9.1 catalogue assertions now verify the current shared source-aware resolver rather than obsolete inline provider branches in `CatalogRepository`.
- These updates align tests with the actual architecture; they do not weaken provider routing, authentication, download or recovery checks.

## Retained R4.19 functionality

- TiviMate-derived API/media request identity and Xtream VOD download profile.
- Provider-origin download startup, bounded CDN redirects, safe cross-origin header filtering, Matroska/MKV detection, validated byte-range resume, overlap verification and deterministic Xtream 404 recovery only after the provider URL changes.
- Shared source-aware playback/download resolution; separate M3U, Xtream and Stalker handling.
- Stalker production code unchanged.
- Gradle 8.11.1 / AGP 8.10.1 / Kotlin Gradle Plugin 2.2.21 alignment; compile SDK 36; Java 17 bytecode; wrapper JAR included.

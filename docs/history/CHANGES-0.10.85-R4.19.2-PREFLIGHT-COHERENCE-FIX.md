# AUREA IPTV Player 0.10.85 — R4.19.2

**Application:** `com.techgorb.iptvplayer.native`  
**Version:** `0.10.85`  
**Version code:** `180`  
**Base:** R4.19.1 selected Xtream catalogue / reference-capture / VOD download candidate

## Fix for the reported Windows Stage 7 failure

The R4.19.1 source ZIP contained a stale regular-expression assertion in `tests/check-0.10.83-source-import-and-xtream-fallback.ps1`: it searched the CI workflow for a `0.10.84` test filename, while the workflow correctly runs `check-0.10.83-source-import-and-xtream-fallback.py`. The source tree had the right filename, but the ZIP had been packaged before the correction was included.

R4.19.2:

1. Aligns the PowerShell assertion with the actual `0.10.83` CI filename and explicitly rejects the stale `0.10.84` name.
2. Strengthens the matching Python regression contract so future runs verify the exact PowerShell assertion as well as the workflow and Windows batch references.
3. Uses raw Python regex strings so the test does not emit invalid-escape warnings.
4. Removes a duplicate `PlaylistUrls.kt` source argument from `run-stalker-secondary-memberships.sh`. The fixture still passes, without the duplicate-source-root compiler warning.

No production application Kotlin logic, provider behaviour, application ID, version name or version code changed in R4.19.2. It is a source-package/preflight correction only.

## Retained production behaviour

- Credentialed `get.php` sources authenticate with their matching Xtream API and use the selected Xtream Live/Movies/Series catalogue.
- Failed authentication or incomplete selected-catalogue scans abort staging and retain the previous committed library; they do not fall back to importing the full playlist.
- Ordinary M3U sources without a credentialed companion continue through the M3U playlist importer; signed direct M3U stream URLs remain authoritative.
- Xtream movie/series details use first-nonblank ID/extension/direct-source fallbacks.
- TiviMate-derived VOD redirect, CDN header, Matroska and byte-range/resume coverage remains in place.
- Stalker production source code remains unchanged; Stalker regression fixtures were rerun.

# AUREA IPTV Player 0.10.86 — R4.19.3

**Application ID:** `com.techgorb.iptvplayer.native`  
**Version:** `0.10.86`  
**Version code:** `181`  
**Base:** R4.19.2 selected Xtream catalogue and preflight-coherence candidate

## 1. Reference captures are not app content

The user-provided TiviMate captures were supplied as reference evidence only. They are not a runtime dependency and are not bundled as packet captures.

- There are no `.pcap` or `.pcapng` files in the source tree or release ZIP.
- Production `app/src/main` contains no TiviMate or PCAP references and no TiviMate User-Agent string.
- AUREA API, M3U fallback, playback and download defaults identify the actual client as `AUREA IPTV Player (Android <release>)`.
- Existing source/playlist User-Agent headers and the user's per-source `Match Player` / `Custom` download choices remain supported.
- The sanitized category-count CSV under `tests/` is a test-only fixture. It contains redacted count/category observations, not packet data, credentials, tokens or URLs; app source/resources do not reference it.
- Production comments and user-facing MAC-help text were made provider-neutral so reference-app branding does not leak into the product.

## 2. Correct the VOD Range preflight false failure

The Windows Stage 7 VOD preflight searched the resume policy with the operands in the wrong order. Production Kotlin correctly validates a known range-body length with `responseBodyLength == declaredRangeBytes`; the old preflight incorrectly searched for `declaredRangeBytes == responseBodyLength`.

R4.19.3:

1. Updates the PowerShell assertion to match the actual Kotlin policy.
2. Keeps checks for a valid `Content-Range`, requested start offset, end/total window and response-body length.
3. Adds edge-case tests for unknown response length (where final streamed-byte validation remains authoritative), invalid/missing range starts, invalid end/total values and mismatched body length.
4. Renames the Stage 7 summary to `REFERENCE-CAPTURE / VOD PREFLIGHT FAILED`, rather than presenting the reference capture as an app component.
5. Retains overlap validation and provider-issued URL refresh rules; no retries occur against an unchanged Xtream VOD URL.

## 3. Build-gate consistency improvements

The release gate now checks more than source-test filenames:

- All 133 local Python/shell file references in the CI workflow must exist.
- Every PowerShell `-File` script called by the Windows batch must exist (24 references).
- All 12 Windows stage markers must be present.
- All four master Windows release gates must enforce version `0.10.86` / code `181`.
- Historical checks that still expected `0.10.85` / `180`, or the old batch title without the AUREA brand, were corrected.

## 4. Provider compatibility retained

- Credentialed `get.php` imports still authenticate to the matching Xtream API, use the selected Live/Movies/Series catalogue, fail closed on incomplete scans and preserve the previous committed library.
- Ordinary M3U imports remain separate; direct signed M3U URLs are not rewritten.
- Xtream server discovery, VOD/series details, direct-source fallback, authoritative media IDs/extensions and URL-change-only 404 recovery remain.
- Stalker implementation remains independently routed and its authentication, paging, search, category and media-link regression coverage remains.
- VOD transfer still begins at the provider URL, follows redirects within bounded policy, preserves safe Range/identity transport headers, detects Matroska and validates resumed byte windows.

No APK is included. No production provider protocol or source type was removed.

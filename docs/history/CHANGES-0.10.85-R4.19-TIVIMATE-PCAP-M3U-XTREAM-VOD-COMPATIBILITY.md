# AUREA IPTV Player 0.10.85 — R4.19 changes

**Version:** 0.10.85  
**Version code:** 180  
**Application ID:** `com.techgorb.iptvplayer.native`  
**Base:** 0.10.84 / R4.18.2 source

## Main changes

1. Added a non-blocking optional Xtream companion path for credentialed M3U `get.php` sources. Unsupported/slow API auth falls back to the actual M3U playlist. An incomplete API catalogue is aborted and retried from a fresh staging session before direct playlist import. Direct signed M3U URLs remain authoritative.
2. Matched Xtream-backed VOD downloads to the TiviMate media user-agent observed in both recent captures (`TiviMate/5.3.3 (Android 15)`). The older external-client user-agent is no longer the default for matching TiviMate traffic.
3. Added the captured `Icy-MetaData: 1` marker to Xtream-backed VOD download requests, including refreshed requests. Explicit source/playlist values are preserved; plain direct M3U and Stalker do not receive this Xtream-only injected header.
4. Kept identity encoding, provider-origin transfer startup, bounded provider-to-CDN redirects, safe cross-origin header filtering, Matroska/MKV handling, validated 206 Content-Range resume, 64 KiB overlap verification when no validator exists, large-file cap and Xtream changed-URL-only 404 recovery.
5. Corrected historical build-gate identity assertions and the Windows build banner to 0.10.85 / code 180. Retained the R4.18.2 Stage 7 comment-stripping fix that prevents PowerShell from misreading a safety comment as a credential leak.
6. Preserved Stalker production implementation. Its captured-wire and long-series/search tests are rerun as regression coverage.

## Historical build fixes retained

- Gradle wrapper JAR is included in the archive; the earlier R4.18 packaging omission is not repeated.
- Gradle/AGP/Kotlin/API/JDK alignment remains Gradle 8.11.1, AGP 8.10.1, Kotlin Gradle Plugin 2.2.21, compile SDK 36 and Java 17 bytecode.
- Earlier fixes for Kotlin imports, lambda/SAM conversions, AndroidX `OptIn`, Media3 `UnstableApi`, API 36/LibVLC compatibility, JAXP Android compatibility, player cache keys and Windows preflight false positives are preserved and regression-checked.
- No global lint suppression, disabled `abortOnError`, or Lint baseline bypass was added.

## Known verification boundary

The isolated Kotlin/JVM tests and source/preflight guards passed as listed in the validation report. The full historical 130-script sweep did not finish within the hosted execution window; two stale version assertions found during that sweep were corrected and rerun. Android Gradle compilation, Android unit tests, official Android Lint, APK assembly/signing, PowerShell execution and live provider/device tests were not run in this environment.

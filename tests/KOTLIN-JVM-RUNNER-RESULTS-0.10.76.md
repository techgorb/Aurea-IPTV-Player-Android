# AUREA 0.10.79 Kotlin/JVM runner results

**Release:** 0.10.79 / versionCode 170  
**Audit date:** 2026-11-23

All 44 top-level `tests/run-*.sh` Kotlin/JVM runners completed successfully when run individually/sequentially in bounded batches. A later combined repeat of two long Stalker runners hit the command time limit; this is not recorded as a test failure. The repository-index runner was confirmed passing in that repeat, and both it and the secondary-membership runner had already passed individually after their harness fixes.

## Runner inventory

- `run-content-redirect-tests.sh`
- `run-download-rate-estimator-tests.sh`
- `run-download-user-agent-policy-tests.sh`
- `run-downloaded-subtitle-parser-tests.sh`
- `run-epg-parser-tests.sh`
- `run-epg-timeline-tests.sh`
- `run-episode-page-positions-only.sh`
- `run-iptv-request-profile-tests.sh`
- `run-large-series-tests.sh`
- `run-mac-validation-tests.sh`
- `run-mobile-episode-sort-policy.sh`
- `run-native-core-tests.sh`
- `run-playback-network-policy-tests.sh`
- `run-playlist-url-tests.sh`
- `run-portable-backup-crypto-tests.sh`
- `run-provider-response-tests.sh`
- `run-provider-url-normalizer-tests.sh`
- `run-scheduled-backup-policy-tests.sh`
- `run-stalker-all-only-tests.sh`
- `run-stalker-captured-wire-tests.sh`
- `run-stalker-catalog-tests.sh`
- `run-stalker-episode-paging-only.sh`
- `run-stalker-handshake-tests.sh`
- `run-stalker-repository-index-tests.sh`
- `run-stalker-route-compatibility.sh`
- `run-stalker-search-paging-tests.sh`
- `run-stalker-secondary-memberships.sh`
- `run-stalker-user-diagnostic-tests.sh`
- `run-stalker-vod-paging-regression.sh`
- `run-stalker-vod-tests.sh`
- `run-subtitle-file-importer-smoke.sh`
- `run-tivimate-reference-tests.sh`
- `run-tmdb-match-policy-tests.sh`
- `run-tv-focus-tests.sh`
- `run-usage-ledger-tests.sh`
- `run-vod-continuation-tests.sh`
- `run-vod-prefetch-tests.sh`
- `run-vod-rail-fetch-tests.sh`
- `run-xmltv-import-tests.sh`
- `run-xtream-m3u-api-capability-tests.sh`
- `run-xtream-m3u-companion-tests.sh`
- `run-xtream-m3u-export-variant-tests.sh`
- `run-xtream-path-segment-tests.sh`
- `run-xtream-vod-extension-policy-tests.sh`

## Harness repairs included in this package

Three Stalker runner scripts compile `CatalogRepository.kt`, which now imports the M3U companion abstractions. Their standalone compiler commands now include `XtreamM3uCompanion.kt`, `XtreamM3uApiCapability.kt`, and the minimal Android `Context` test stub. The fake Xtream provider was brought into line with the API surface required by the repository test. These fixes affect test scaffolding, not production app behavior.

The GitHub Actions workflow now executes the repository-index and secondary-membership tests as part of the provider/catalogue regression group. The user-diagnostic runner is also repaired and locally verified.

## Warnings

The Stalker test fakes emit Kotlin compiler warnings for unused stub parameters. Other test-only warnings include redundant non-null assertions and a continuation override parameter-name mismatch. These are in test scaffolding; no corresponding production app warning was emitted by these JVM test runs. This is not a substitute for the Android Gradle compiler's warnings.

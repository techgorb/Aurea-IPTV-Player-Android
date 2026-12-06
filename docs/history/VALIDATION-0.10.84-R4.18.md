# AUREA IPTV Player 0.10.84 — R4.18.2 validation report

## Candidate identity

- Version name: `0.10.84`
- Version code: `179`
- Application ID: `com.techgorb.iptvplayer.native`
- Base: R4.17 (0.10.83 / code 178)

## Passed: source and protocol contracts

| Area | Result |
|---|---:|
| Provider refresh recovery (Xtream/Stalker) | 17/17 |
| Pure Kotlin provider retry policy | 8/8 |
| Cross-source routing | 37/37 |
| Source-import retention and Xtream detail fallback | 13/13 |
| Xtream authoritative media-location recovery | 15/15 |
| TiviMate-derived request profile and internal-download flow | 24/24 |
| Offline download protocol/preflight | 23/23 |
| Offline media/download contract | 24/24 |
| Automatic playback-management contract | 32/32 |
| Kotlin Context/shared-source resolver compile-fix contract | 9/9 |
| Build-gate inventory | 130 CI-local Python/shell references resolved |
| Windows script encoding | 35/35 ASCII-only |

Additional focused Kotlin/JVM fixture runners passed for:

- M3U streaming parser/native models, route classification, redirects, TS export normalization, signed playlist URLs, credential-bearing URLs, pipe headers, Basic auth and URL normalization.
- Xtream API/media request profile, server-info/media-base selection, `direct_source`, VOD extension validation, encoded IDs, verified M3U companion capability and export variants.
- Stalker captured VOD category/search/movie/series request format, catalog and route compatibility, 1,200/1,391-episode paging, secondary category memberships, search paging and repository indexing.
- TiviMate reference episode/search suite: 1,200 episodes across 60 pages, 1,391 episodes across 100 pages, direct final-page access and a 51-result multi-page global search fixture.
- Content redirect parser, progressive resume policy, provider Basic-auth policy, provider refresh retry policy and media request profiles.

The `run-stalker-all-only-tests.sh` runner passed when rerun separately: All-category Movie/Series results remain available when the provider returns empty category-specific pages, and diagnostics are redacted. One combined Stalker runner batch exceeded the hosted execution limit, so the focused captured-wire/catalog/VOD/paging/search/repository-index results are reported separately. The full top-level Python regression sweep did not complete within the hosted execution window; only individually completed tests are counted above.

## R4.18.2 Windows preflight repair

The user's Windows Stage 7 run reached the multi-source checks and failed only the Stalker portal-credential guard. Inspection showed a case-insensitive PowerShell text search scanning the entire Kotlin policy file, including the explanatory comment stating that portal cookies and bearer tokens are *not* copied. The executable helper code does not inject portal Cookie or Authorization headers.

R4.18.2 changes both the Windows PowerShell and Python contracts to strip block/line comments before scanning executable policy code, and confirms the media helper takes only the provider-issued URL and user-agent inputs. The cross-source Python suite now passes 37/37. PowerShell itself is not installed in the authoring environment, so this corrected `.ps1` has not been executed here; the Windows 12-stage build must be rerun on the user's laptop.

## Stage 7 correction

The prior Stage 7 output complained about Xtream 404 and Stalker 401/403 recovery. R4.18 now has explicit source contracts for both behaviors:

- Xtream VOD recovery uses verified Xtream capability and authoritative detail responses, and refuses a retry unless the provider's media URL changes.
- WorkManager does not retry deterministic 404; diagnostics remain URL/credential-redacted.
- Stalker recovery drops the shared stale session in `SourceMediaResolver` before acquiring a new portal session and playback URL.
- Stalker download recovery allows a new `create_link` URL or rotated MAG request headers; it does not retry unchanged link/header pairs.

The source and PowerShell contract text was checked statically. PowerShell itself was not available in this authoring environment, so Windows Stage 7 has not been executed here.

## TiviMate packet-reference boundary

The exact TiviMate API request profile and the separate Paprika external-download request profile passed their source contract tests. The preserved download capture documents a provider-to-CDN HTTP 302 and a Matroska response; it does not contain a completed transfer or a Range request. The original raw PCAP/PCAPNG binary was not present in the accessible project files for a fresh packet replay. The compatibility report identifies which findings are packet-derived and which behaviours are fixture/source checks.

## Not run / not verified

- Android Gradle Kotlin type compilation (`:app:compileDebugKotlin`).
- Android Gradle unit-test task.
- Official Android Lint (`:app:lintDebug`).
- Debug APK assembly, signing or installation (`:app:assembleDebug`).
- Actual execution of the 12-stage Windows PowerShell/batch build.
- Fresh install/upgrade, real provider authentication, category scan, Live/Movie/Series playback, provider 401/403/404 recovery, CDN redirects, progressive download completion/resume, HLS/DASH playback/download and multi-hour playback on a physical device.

No `ANDROID_HOME` or `ANDROID_SDK_ROOT` is configured in this environment. The wrapper requires Gradle 8.11.1 from `services.gradle.org`, which was unavailable in earlier build attempts. There is no basis to claim that an APK has been built or that the Android compiler/official Lint passed.

## Release status

**Source candidate only — not an APK-verified release.** Build on Windows with `BUILD-IPTV-PLAYER-WINDOWS.bat`; install only if all 12 stages end in `BUILD SUCCESSFUL`. Then test all three source families against multiple independent provider implementations. Passing a captured fixture or static contract cannot guarantee compatibility with every proprietary API fork, Stalker portal, CDN, DRM or device-binding policy.

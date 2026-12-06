# AUREA IPTV Player 0.10.85 — R4.19 validation report

## Candidate identity

- Version name: `0.10.85`
- Version code: `180`
- Application ID: `com.techgorb.iptvplayer.native`
- Base: 0.10.84 / R4.18.2 source
- Gradle wrapper: Gradle 8.11.1 (wrapper JAR present in source archive)
- Android Gradle Plugin: 8.10.1
- Kotlin Gradle Plugin: 2.2.21
- Compile SDK: 36; target SDK: 34; Java bytecode target: 17

## Passed source and build-contract checks

| Check | Result |
|---|---:|
| New reference capture M3U/Xtream/VOD source contracts | 21/21 |
| M3U / Xtream companion and direct-playlist fallback contracts | 25/25 |
| Cross-source provider routing | 37/37 |
| Source import and Xtream detail fallback | 13/13 |
| Xtream / Stalker changed-link recovery | 17/17 |
| TiviMate request-profile/wire compatibility contracts | 24/24 |
| Internal VOD download flow contracts | 25/25 |
| Offline-download preflight/runtime source contracts | 24/24 |
| Gradle dependency/toolchain configuration audit | Passed |
| CI build-gate completeness | 131 referenced Python/shell files resolved; 4 PowerShell release identity gates aligned |
| Windows PowerShell/CMD encoding | 36/36 ASCII-only |

Additional source-level tests passed for provider redirects, cross-origin credential filtering, M3U Basic authentication, Xtream media base/server_info resolution, VOD extension selection, direct_source fallback, series route construction, M3U signed links/pipe headers, file-extension/MIME handling, deterministic 404 recovery, WorkManager download dispatch and download diagnostics redaction.

## Passed Kotlin/JVM fixture runners

- Kotlin native models and streamed M3U parser.
- M3U playlist URL parsing (embedded credentials, signed values, output format and per-entry headers).
- Provider URL normalization and Basic-auth policy.
- Captured TiviMate API, progressive media and M3U request profiles.
- Download user-agent policy: TiviMate default, explicit override precedence, ICY header insertion/preservation, and no Xtream-only injection for direct M3U/Stalker.
- Progressive resume planning, validators, 64 KiB overlap and byte matching.
- Content redirect parsing, including relative redirects and HTTPS downgrade checks.
- Provider-refresh retry policy (8/8 cases).
- Stalker captured-wire suite.
- TiviMate reference series/search suite: 1,200 episodes across 60 pages; 1,391 episodes across 100 pages; direct access to the final page; and multi-page global search fixtures.
- Xtream M3U companion parser and per-source capability state.
- Xtream export variants, encoded path segments and VOD extension/server-info/direct-source policy.

## Kotlin syntax and historical compiler/Lint regression checks

- Kotlin PSI parsed **242 application and test Kotlin files** with no syntax-error nodes. This is syntax parsing only, not Android type compilation.
- Historical targeted compiler checks passed for the previously reported Kotlin import, SAM/listener, context, FrameLayout layout-param, Media3 result/metadata, JAXP Android compatibility and download-worker causes.
- Historical AndroidX/Media3 `OptIn` and Lint guards passed, including the prior Back-handler, `UnstableApi`, Android Auto session, and subtitle/UI import fixes.
- No project-wide Lint bypass, `abortOnError=false`, or Lint baseline bypass was introduced.
- The source-level mobile/general release audits passed their structural checks.

## Windows build/preflight corrections

- The earlier Stage 7 false positive caused by scanning a Kotlin comment for the words “cookies” and “bearer” is retained as fixed: the Stalker credential rule checks executable code after stripping comments.
- Current release identity (0.10.85 / 180) is updated across build scripts and historical regression guards.
- Old version assertions in the download-storage, OTT stabilization and compiler-hotfix checks were found during the historical sweep, updated and individually rerun successfully.
- The wrapper JAR, wrapper properties, `gradlew.bat` and Windows build batch are included.
- The new PCAP-derived PowerShell guard is wired into Windows Stage 7; the CI Python gate is wired into the GitHub workflow.

## Full historical sweep limitation

There are 130 top-level `tests/check-*.py` scripts. A single aggregate sweep was attempted but the hosted execution window expired after the first portion of the list. It found stale release-identity assertions, which were fixed and rerun individually. The report does **not** claim that all 130 Python scripts completed in one full sweep. Provider-specific, VOD-download, Gradle configuration, Kotlin compiler-fix and Lint-fix checks listed above were run individually and passed.

## Not run / not verified

- The Android Gradle build could not start. `bash gradlew --version` attempted to fetch Gradle 8.11.1 but DNS resolution for `services.gradle.org` failed (`UnknownHostException`).
- This environment has no configured `ANDROID_HOME` or `ANDROID_SDK_ROOT` and no Android SDK platform `android.jar`.
- No Android Gradle `compileDebugKotlin`, `testDebugUnitTest`, official `lintDebug`, `assembleDebug`, signing or APK install was completed.
- No PowerShell 5.1/7 executable exists in this authoring environment. The 12-stage Windows batch and the PowerShell Stage 7 scripts were source/encoding/contract checked but not executed here.
- No real IPTV account was contacted. No live provider VOD download, byte-range interruption/resume, offline playback, long-running stream or Samsung device UI test was performed in this environment.
- The PCAPs contain partial traffic and do not prove a complete 5.5–8.05 GB movie file was received.

## Release status

This is a **source candidate** with the PCAP-derived compatibility changes and extensive isolated regression coverage. It is not a build-verified APK. The Windows 12-stage build and live-provider/device acceptance remain required before calling the candidate fully verified.

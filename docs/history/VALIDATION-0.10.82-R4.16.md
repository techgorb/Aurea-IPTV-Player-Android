# R4.16 source validation report

**Release identity:** 0.10.82 / versionCode 177  
**Candidate:** Multi-source reliability source package  
**Validation type:** source/static and focused JVM policy checks, not a built APK

## Passing checks

### Cross-source policy and provider regressions

- R4.16 cross-source routing: **36/36** static assertions.
- Playback stability: **23** assertions.
- Xtream media-location recovery: **15/15**.
- R4.15 Xtream server-resolution regression, updated for shared resolver behavior:
  **14/14**.
- Download preflight/runtime regression: **22/22**.
- PCAP-referenced internal-download contracts: **24**.
- Phone preflight regression contract: **64/64**.
- R4.14 Cast integration: **34/34**.
- R4.15 Cast VOD handoff: **23/23**.

### Focused JVM tests

- Provider response handling: **11** checks passed.
- Provider URL normalization, including common copied Xtream URLs and encoded
  credentials: passed.
- Xtream RFC 3986 path encoding: passed.
- Xtream M3U API capability: passed.
- Xtream M3U companion parsing: passed.
- Xtream export URL variants: passed.
- Xtream VOD extension and server/media-location policies: passed.
- Playback backend policy and cross-origin media redirect policy: passed.
- URL-embedded Basic-auth policy: passed.
- Stalker/MAG media request policy: passed.

### Source, resource and release checks

- Kotlin PSI syntax parser: **240** application/test Kotlin files, zero syntax errors.
  This is syntax validation only, not Android type compilation.
- Android XML: **34** files parsed successfully.
- Embedded UTF-8 BOM scan: **0** occurrences across **148** Kotlin/Java source files.
- Cast receiver JavaScript: `node --check` passed.
- `scripts/release-audit.py`: passed.
- `scripts/mobile-release-audit.py`: passed.
- Gradle configuration audit: passed for Gradle 8.11.1, AGP 8.10.1, Kotlin Gradle
  Plugin 2.2.21, compile API 36, target API 34 and Java 17 bytecode.
- CI build-gate completeness: **127** referenced Python/shell files resolved.
- Windows PowerShell/CMD encoding audit: **33** scripts ASCII-only.
- Windows batch file was restored to ASCII CRLF line endings.
- No project-wide Lint bypass, `abortOnError=false` or Lint baseline was introduced.
- R4.16 multi-source PowerShell preflight is wired into Windows stage [7/12].

## Not completed / not verified

The Android Gradle build could not start. The wrapper attempted to download Gradle
8.11.1 and failed with `UnknownHostException: services.gradle.org`. No Android SDK
is configured in this environment. Therefore these tasks have **not** been verified:

- `:app:compileDebugKotlin` on the Android Gradle toolchain
- `:app:testDebugUnitTest`
- `:app:lintDebug` (official Android Lint)
- `:app:assembleDebug` or APK signing
- The actual Windows PowerShell 12-stage build
- Physical-device, provider-account, long-duration and real CDN playback/download
  tests, including Xtream and Stalker refresh against live services

Some larger Stalker captured-wire/route/handshake integration runners exceeded this
environment's execution limit and are not counted as passing. The focused Stalker
media-request policy test did pass.

## Release instruction

Do not install or describe this source candidate as a verified APK. On Windows,
extract to a new empty folder and run `BUILD-IPTV-PLAYER-WINDOWS.bat`. Install only
if all 12 stages finish with `BUILD SUCCESSFUL`. If the build fails, preserve and
share `build-output.txt` and, if produced, `app/build/reports/lint-results-debug.txt`.

Static resolver coverage cannot guarantee every proprietary IPTV panel, CDN, DRM
or provider-specific header arrangement. Verify each source and representative
Live/VOD/Series playback and download on the target device before release.

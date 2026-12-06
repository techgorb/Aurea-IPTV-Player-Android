# R4.17 validation report — 0.10.83 / 178

## Passed source-level checks

- New source-import and Xtream detail fallback contract: **13/13**.
- Shared M3U/Xtream/Stalker provider routing: **36/36**.
- Phone preflight and playback/download safety contracts: **64/64**.
- R4.13.2 Kotlin compiler regression contract: **6/6**.
- Xtream media-server and `direct_source` resolution: **14/14**.
- Xtream Kotlin policy tests: passed, including `server_info`, VOD detail fallback and URL-safety policy.
- Playback backend and media redirect policy tests: passed.
- Provider Basic Auth policy test: passed.
- Stalker media request policy test: passed.
- Build-gate completeness: **128 CI-local references found; all 4 PowerShell release identity gates match 0.10.83 / 178**.
- Windows script encoding: **34 PowerShell/CMD scripts checked; ASCII-only and CRLF batch file confirmed**.
- Gradle configuration contract: passed (Gradle 8.11.1 wrapper, AGP 8.10.1, Kotlin Gradle Plugin 2.2.21, Java 17 bytecode, SDK/API configuration and version identity).
- Updated historical tests for source retention, Stalker refresh flow and current delivery behavior passed.
- ZIP integrity and SHA-256 are checked at packaging time.

These are source-level, isolated policy and static-contract checks. They are not equivalent to compiling the Android application or testing it against a live provider.

## Not verified in this environment

- Android `compileDebugKotlin` / full Kotlin type compilation.
- Android unit-test task.
- Official Android Lint.
- Debug APK assembly.
- Windows PowerShell execution of the 12-stage batch.
- Fresh-install or upgrade-install behavior on a physical Android phone.
- Catalogue import against the user's actual M3U, Xtream and Stalker servers.
- Xtream Movie and Series playback against the user's actual provider.

The Gradle wrapper attempted to download Gradle 8.11.1 but failed because this environment could not resolve `services.gradle.org` (`UnknownHostException`). No Android SDK is configured in this environment. The standalone Kotlin PSI script could not run because its IntelliJ PSI dependencies were unavailable on the standalone `kotlinc` classpath; no PSI result is claimed.

## Required release verification on Windows

Run `BUILD-IPTV-PLAYER-WINDOWS.bat` from the extracted project folder. The script retains the 12-stage preflight and requires the actual Android Kotlin compile, unit tests, official Lint and APK assembly. Install the APK only when the script displays **BUILD SUCCESSFUL**.

After installation, verify the About/Diagnostics screen reports **0.10.83 (178)**. Then test:

1. Add one M3U source, open Live, Movies and Series, and play a known-good M3U title.
2. Add one Xtream source, open Live, Movies and Series, then play one Movie and one Series episode.
3. Add one Stalker source, open Live, Movies and Series, and play a known-good channel/title.
4. For each source, leave and reopen the relevant library and confirm the source remains selected and visible.
5. To test the original failure specifically, repeat source addition and note whether counts appear and whether any later catalogue error occurs.

If Xtream still returns 404 or any catalogue import fails, export/copy the app diagnostics after reproducing it. The new catalogue events include the failing phase. Do not share provider passwords, MAC credentials, full stream URLs or raw credentials; sanitized diagnostics are sufficient for the next investigation.

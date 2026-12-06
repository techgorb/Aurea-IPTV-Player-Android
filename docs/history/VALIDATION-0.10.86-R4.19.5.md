# AUREA IPTV Player 0.10.86 — R4.19.5 validation report

## Release identity and scope

- Application ID: `com.techgorb.iptvplayer.native`
- `versionName`: `0.10.86`
- `versionCode`: `181`
- Source revision: R4.19.5
- R4.19.5 changes Windows preflight scripts, CI wiring, regression-test harnesses and documentation only. `app/` is byte-for-byte unchanged from R4.19.4; no production Kotlin, Android resources, manifest, dependency or runtime behavior changed.

## What was corrected

1. R4.11 and R4.12 Windows preflight wrappers no longer launch Python. They now contain PowerShell-native checks corresponding to the 28 R4.11 and 29 R4.12 Python contract assertions. Their text matching normalizes LF/CRLF line endings.
2. R4.9.3's Lint preflight no longer checks stale `0.10.84` script paths; it checks the actual `0.10.80` PowerShell and CI Python filenames.
3. Stage 7 now starts with a portability/package gate. It verifies every PowerShell file referenced by the Windows batch exists, checks the twelve stage markers are present in order, and scans the project PowerShell scripts for `python`, `python3` or `py` process launches. It also checks the batch itself for a Python launch.
4. If a new laptop has no existing `.android/debug.keystore`, Stage 10 warns and permits Gradle to create its default debug key. It never overwrites or deletes an existing key. The warning explains that a newly generated key cannot update an app signed with the previous key; restore the previous laptop's key to preserve in-place app updates.
5. CI now explicitly invokes every Python regression file and every Kotlin/JVM shell runner: 135 Python files and 50 `run-*.sh` runners. The portability contract checks these references so additions cannot silently be omitted.
6. Removed a duplicate `PlaylistUrls.kt` source argument from `run-stalker-user-diagnostic-tests.sh`. The test had passed but Kotlin emitted a duplicate-source-root warning.

## Source and regression checks completed

| Area | Result |
|---|---:|
| Standalone Python regression scripts | **135/135 passed** (four bounded batches) |
| Windows portability / package / CI coverage contract | **28/28 passed** |
| Build-gate completeness | **186 CI-local Python/shell references and 25 PowerShell build references resolved** |
| Windows stage markers | **12/12 present and ordered** |
| Windows PowerShell/CMD encoding | **37/37 scripts ASCII-only** |
| R4.11 Python reference contract | **28/28 passed** |
| R4.12 Python reference contract | **29/29 passed** |
| R4.13 Minimal Dark Python reference contract | **27/27 passed** |
| R4.9.3 Lint blocker Python regression | **10/10 passed** |
| Windows phone preflight source contract | **64/64 passed** |
| Kotlin PSI syntax parse | **242 application/test Kotlin files parsed** |
| XML/resource syntax | All Android resource XML and `AndroidManifest.xml` parsed |
| GitHub Actions workflow | YAML syntax parsed; all 135 Python tests and all 50 Kotlin/JVM shell runners explicitly referenced |
| Release audits | Phone release audit and mobile release audit passed their source-level checks |

The focused Kotlin/JVM runners re-executed during this audit passed for redirect handling, AUREA request identity and source overrides, progressive byte-range resume, provider Basic authentication and refresh retry policy, Xtream/M3U companion API and export variants, URL normalization and path encoding, Stalker handshake/captured-wire/catalogue/route/category/paging/diagnostics, large series and TiviMate-reference-derived search/VOD flows, TMDB matching, and backup crypto/retention policies. The Stalker diagnostic runner passed again after its duplicate Kotlin argument was removed. These are host-side pure-Kotlin test runners, not a substitute for the Android Gradle build.

### Build configuration checked statically

- Gradle wrapper: 8.11.1; wrapper JAR present (43,453 bytes).
- Android Gradle Plugin: 8.10.1.
- Kotlin Gradle Plugin: 2.2.21.
- JDK support gate: 17–22; Java/Kotlin bytecode target: 17.
- `compileSdk`: 36; `targetSdk`: 34; `minSdk`: 29.
- Media3 modules pinned consistently at 1.5.1; LibVLC pinned at 3.7.7.
- Gradle repositories, wrapper launchers, imports, duplicate top-level declarations, CI/build-gate references and release identity passed their source audits.

## What is not verified here

This environment does **not** have Windows PowerShell/PowerShell Core, an Android SDK (`android.jar`), or a cached Gradle 8.11.1 distribution. The wrapper was explicitly invoked with `./gradlew --no-daemon --version`; it failed before Gradle could start because DNS could not resolve `services.gradle.org` (`java.net.UnknownHostException`). Consequently:

- The Windows batch and native PowerShell scripts were source/encoding/path/contract checked, but not executed by a Windows PowerShell runtime here.
- The actual Android Kotlin type compilation with Kotlin Gradle Plugin 2.2.21 was not run.
- `:app:testDebugUnitTest`, official Android `:app:lintDebug`, and `:app:assembleDebug` were not run.
- No APK was assembled, signed, installed or tested on a physical phone/provider.

The available standalone `kotlinc` is 1.9.0. It ran the pure-Kotlin regression runners and the Kotlin PSI parser, but it is not the configured KGP 2.2.21 Android compiler. PSI parsing verifies syntax only, not Android symbol/type resolution. No build is described as APK/build-verified until the full Windows 12-stage process completes these real Gradle tasks.

## Signing note for a new laptop

A new debug signing key permits a first build, but Android will reject it as an in-place update to an existing installation signed with a different key. Copy the previous laptop's `%USERPROFILE%\.android\debug.keystore` before building when the installed app's data must be retained. Uninstalling the old app can remove local data; back up first.

## Package integrity

The source ZIP is checked after creation and again after extracting it to a clean verification directory. It must contain `gradlew`, `gradlew.bat`, `gradle/wrapper/gradle-wrapper.properties`, and the 43,453-byte `gradle-wrapper.jar`. It excludes APKs and raw `.pcap`/`.pcapng` captures. The production Android source contains no TiviMate/PCAP/Paprika identity strings or PCAP assets; capture-derived observations remain regression/reference material only.

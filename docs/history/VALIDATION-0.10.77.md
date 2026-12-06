# AUREA IPTV Player 0.10.77 — build and regression audit

**Candidate:** `0.10.77` / **versionCode:** `168`  
**Application ID:** `com.techgorb.iptvplayer.native`  
**Audit date:** 2026-11-24  
**Source basis:** LibVLC-first 0.10.77 source, including the Windows preflight correction, API 36 toolchain correction and the Kotlin compile-error fixes from the latest supplied Windows build log.

## 1. Diagnosis of the latest supplied Android build failure

The first supplied log progressed beyond the earlier `[3/12]` Windows-preflight false failure and exposed the LibVLC/API 36 AAR metadata mismatch. After that toolchain correction, the newest supplied log reached actual Android Kotlin compilation and reported two unresolved references:

- Previous failed task: `:app:checkDebugAarMetadata` due to `org.videolan.android:libvlc-all:3.7.7` requiring API 36 while the app compiled against API 35. That was addressed by the API 36 toolchain change documented below.
- Latest failed task: `:app:compileDebugKotlin`.
- `PlaybackRecoveryManager.kt:497`: unresolved reference `state` inside class-level `resolveUrl(...)`.
- `VlcFallbackActivity.kt`: unresolved reference `speedButton` at lines 255–257, 365, 633.

The newest error is a genuine Kotlin source issue, not an SDK metadata error or JDK issue. The build log shows that AAR metadata checking completed and the Kotlin compiler started.

## 2. Corrections made

| File / area | Correction |
|---|---|
| `PlaybackRecoveryManager.kt` | Pass `state.context` into `resolveUrl(context, ...)`; use the passed `Context` for the Xtream M3U capability rather than an out-of-scope `state`. |
| `VlcFallbackActivity.kt` | Declare `private lateinit var speedButton: TextView` as an Activity property before its existing layout creation and click-handler references. |
| `scripts/check-phone-regressions.ps1` and historical source checks | Updated stale resolver-signature expectations and added direct compile-fix declarations to the Windows preflight. |
| `tests/check-0.10.77-kotlin-compile-fixes.py` | Added nine regression guards for both user-reported compile errors and wired the check into CI/Windows preflight. |
| `app/build.gradle.kts` | `compileSdk` raised from 35 to 36 to satisfy LibVLC AAR metadata. `minSdk 29` and `targetSdk 34` are unchanged. |
| `build.gradle.kts` | AGP raised from 8.7.3 to 8.10.1, the API-36-capable line. |
| `gradle/wrapper/gradle-wrapper.properties` | Gradle wrapper distribution updated from 8.9 to 8.11.1, the required minimum for AGP 8.10. |
| `scripts/check-gradle-build-config.ps1` | Updated toolchain pins, JDK checks, API 36 SDK Platform verification and Build Tools 35.0.0 verification. |
| `BUILD-IPTV-PLAYER-WINDOWS.bat` | Early SDK preflight now requires Platform 36 and Build Tools 35.0.0 with actionable installation instructions. |
| `scripts/build-native-debug.ps1` | Updated its SDK platform requirement to API 36. |
| `.github/workflows/android-phone-build.yml` | CI now installs `platforms;android-36` and keeps `build-tools;35.0.0` for `aapt` verification. |
| `tests/check-gradle-build-configuration.py` | Updated its expected AGP, Gradle and compileSdk values; asserts `targetSdk 34` remains unchanged. |
| `tests/check-0.10.77-libvlc-api36-build-compatibility.py` | Added 18 dedicated regression checks for the LibVLC/API 36/toolchain/Windows/CI configuration. |
| `README.md`, `START-HERE-0.10.77.txt`, `CHANGES-0.10.77.md` | Updated the Windows build requirements and explained the compileSdk-only upgrade. |

The upgrade deliberately does **not** raise `targetSdk` or `minSdk`. This resolves the AAR metadata requirement without opting into new Android runtime behaviour or dropping devices currently supported by the app.

The original `[3/12]` false failure from the earlier log remains corrected: its PowerShell master gate checks child script regex literals with literal `.Contains(...)` rather than regex matching the PowerShell source text.

## 3. Toolchain compatibility basis

The selected pinned combination is:

- JDK 17 (the user's reported Java 17.0.20.1 remains supported)
- Gradle Wrapper `8.11.1`
- Android Gradle Plugin `8.10.1`
- Kotlin Gradle Plugin `2.2.21`
- Android SDK Platform / `compileSdk` 36
- Android SDK Build Tools `35.0.0`
- Java/Kotlin bytecode target 17
- `minSdk 29`, `targetSdk 34`
- LibVLC Android `3.7.7`
- Media3 modules aligned at `1.5.1`

Android's official AGP 8.10 release notes state that AGP 8.10 supports a maximum API level of 36, requires Gradle 8.11.1 and JDK 17, and uses Build Tools 35.0.0 by default. Kotlin's compatibility table lists KGP 2.2.20–2.2.21 as fully supporting Gradle 7.6.3–8.14 and AGP 7.3.1–8.11.1, which includes this selected combination.

Official references:
- Android AGP 8.10 release notes: https://developer.android.com/build/releases/agp-8-10-0-release-notes
- Android AGP / Gradle compatibility table: https://developer.android.com/build/releases/about-agp
- Kotlin Gradle Plugin compatibility: https://kotlinlang.org/docs/gradle-configure-project.html

## 4. Validation performed after the Kotlin source corrections

The current package's tests were run in bounded batches. Results:

| Check | Result |
|---|---:|
| Top-level Python regression scripts (`tests/*.py`) | **105/105 passed** |
| New Kotlin compile-fix regression | **9/9 passed** |
| LibVLC/API 36 toolchain regression | **19/19 passed** |
| Automatic playback-management contract | **28/28 passed** |
| LibVLC Media3 fallback contract | **28/28 passed** |
| Historical playback-stability contract | **23/23 passed** |
| Recovery/progress/subtitle preflight contract | **Passed** |
| Windows release-gate identity and CI-local path consistency | **4/4 release gates; 98/98 CI paths resolved** |
| Mobile release source audit | **Passed** |
| General release source audit | **Passed** |

The 105 Python regression scripts include the earlier 104 checks plus the new compile-fix guard. Historical tests and the Windows phone preflight were updated so they expect the context-aware helper signature; no stale `resolveUrl(state.source, ...)` expectations remain. The Windows PowerShell script itself cannot be executed in this Linux container.

Eight standalone Kotlin/JVM shell runners completed successfully during this pass (content redirect, download-rate estimation, download User-Agent, downloaded-subtitle parsing, EPG parser, EPG timeline, episode-page positions and IPTV request profiles). The larger-series runner exceeded the container command time limit. A complete 44-runner sweep is therefore **not claimed for this revision**; the previous revision's 44/44 result is historical and does not replace a rerun after these Kotlin edits.

The user's Gradle log is the only full Android compiler execution available for this revision, and it failed on the two errors listed above. The source corrections and contract tests address those exact errors, but this container has no Android SDK Platform 36 or Windows PowerShell and cannot resolve external hosts to download Gradle 8.11.1. Consequently, this package has **not yet been certified** by a successful Android Gradle compile, official Lint, unit-test task or APK assembly.

## 5. Required local build step

The supplied PC currently reports the SDK root as `%LOCALAPPDATA%\Android\Sdk`. Install these SDK components into that same SDK root using Android Studio **Tools → SDK Manager → SDK Platforms / SDK Tools**:

- **Android 16 / Android SDK Platform 36**
- **Android SDK Build-Tools 35.0.0**

Then extract this updated ZIP into a new clean folder and run `BUILD-IPTV-PLAYER-WINDOWS.bat`. This package corrects the two unresolved-reference errors from the latest `:app:compileDebugKotlin` log and updates the Windows preflight to guard against their return. The Windows batch file checks both SDK package paths before it enters the PowerShell preflight. The Gradle wrapper will download Gradle 8.11.1 if it is not already cached, and Gradle will resolve AGP 8.10.1 and project dependencies from Google Maven/Maven Central. Internet access and accepted SDK licences are required.

The mandatory release tasks remain:

1. `:app:compileDebugKotlin`
2. `:app:testDebugUnitTest`
3. `:app:lintDebug`
4. `:app:assembleDebug`

The release script deletes any stale APK before building and deletes a newly generated APK when any mandatory task fails.

## 6. What has not yet been certified

This container has no Android SDK Platform 36, no Windows PowerShell, and no working network resolution to download the Gradle distribution. Consequently, the following must still be run on the user's Windows machine or a configured CI runner:

- Actual Windows PowerShell `[1/12]`–`[10/12]` preflight execution after Platform 36 / Build Tools 35.0.0 are installed;
- `:app:compileDebugKotlin` Android type compilation after the two unresolved-reference corrections.
- `:app:testDebugUnitTest` Gradle/JUnit tests.
- `:app:lintDebug` official Android Lint.
- `:app:assembleDebug` APK assembly and AAPT package verification.
- APK installation and playback testing on the Samsung S25.

The source-level regression checks do not replace those tasks. This ZIP is an updated source project, **not a claimed successful APK build**.

## 7. Device validation priorities after a successful build

1. Confirm LibVLC-first startup for M3U, Xtream and Stalker LIVE/VOD streams.
2. Confirm automatic Media3 recovery for LibVLC startup failure, provider custom-header requirements, unsupported streams and decoder failure.
3. Verify resume position, playback speed, audio tracks, embedded subtitles and downloaded-subtitle handoff.
4. Re-test the previously reported crash immediately after subtitle download completion.
5. Confirm encrypted offline-cache playback and background-enabled playback remain on Media3.
6. Exercise HEVC/H.265, MPEG-TS, MKV, MP4, AVI, MOV, WebM, HLS and DASH on the target device where the provider supplies these formats.

## 8. Compatibility boundaries

LibVLC broadens container, codec and protocol coverage, but cannot guarantee every desktop VLC format on every Android device. DRM, provider restrictions, custom headers, hardware decoder availability and network behaviour still matter. Background-enabled sessions and protected encrypted adaptive-cache downloads intentionally remain on Media3 to preserve existing service and protected-storage behaviour.


## 9. Kotlin compiler errors reported in the latest Windows log

The two compile errors in the user's latest log have been corrected in this ZIP:

- `PlaybackRecoveryManager.kt`: `resolveUrl` now receives a `Context` and the caller passes `state.context`. The helper does not reference `state`.
- `VlcFallbackActivity.kt`: `speedButton` now has an Activity-level `lateinit` declaration and is initialized by `buildPlayerUi()` before VLC initialization.

The Windows phone preflight now explicitly checks the helper signature, call-site argument and `speedButton` declaration. A dedicated Python regression test with nine assertions is executed by CI. Re-run the full Windows release batch from a fresh extraction to confirm the actual Android compiler accepts the changes and to reveal any subsequent errors, if present.

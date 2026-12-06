# AUREA IPTV Player 0.10.79 — validation and release status

**Candidate:** `0.10.79` / **versionCode:** `170`  
**Application ID:** `com.techgorb.iptvplayer.native`  
**Validation date:** 24 November 2026

## Executive result

The source package passed the available focused and cumulative source/JVM validation. This is **not** an Android APK build certification: the authoring environment has no Android SDK Platform 36 and no Windows PowerShell runtime. The Android Gradle Kotlin compile, Android Gradle unit-test task, official Android Lint and APK assembly were not run here. Do not call the package build-verified until the included Windows build script finishes all 12 stages and produces a fresh APK.

## Checks completed

| Check | Result |
|---|---:|
| Active Python `tests/check-*.py` regression contracts | **104/104 passed** |
| Kotlin/JVM `tests/run-*.sh` runners | **44/44 passed** |
| Kotlin PSI syntax audit across app and test sources | **216 files; 0 syntax issues** |
| Android main-source/resource XML parse | **32 files; 0 malformed** |
| Python `compileall` for `tests` and `scripts` | Passed |
| Bash syntax checks for shell scripts and Gradle wrapper | Passed |
| Gradle / AGP / Kotlin / JDK / API 36 / Media3 / LibVLC alignment | Passed (source/configuration contract) |
| Release-gate completeness | **100/100 referenced CI-local scripts present** |
| Windows release identity guards | **4/4 match 0.10.79 / code 170** |
| Windows PowerShell/CMD encoding | **20 scripts passed ASCII-only check** |
| General and mobile source release audits | Passed (source-level only) |
| GPTv50 category background preferences and Xtream media-location policy | **15/15 focused contracts passed** |
| 0.10.78 4K/background ownership regression updated for OFF-by-default | **25/25 passed** |
| Xtream API 36 / LibVLC compatibility | **19/19 passed** |
| Previously reported Kotlin compile fixes | Passed in historical source-contract suite |

Some Kotlin/JVM test fakes emit warnings for unused fake parameters, redundant non-null assertions, or continuation parameter names. These warnings are confined to test scaffolding; they are not an Android compiler or Lint result.

## 0.10.79 changes validated at source/JVM level

- Live TV, Movies and Series background-play preferences are independently keyed and now default OFF when no preference exists. Existing saved preferences are read unchanged. GPTv50's distinct Live/Movie/Series setting names and its selection of the matching category value are checked by regression contracts.
- Xtream media-location policy validates provider-returned stream IDs and extension tokens. It rejects path separators/traversal and keeps a playback locator separate from the local MediaEntry ID/UID.
- Playback and offline download 404 paths request `get_vod_info` / `get_series_info`, rebuild only from provider-returned ID/extension, and retry only if the URL changes. The download path reapplies the selected User-Agent and `Accept-Encoding: identity` after rebuilding.
- The app does not cycle through guessed file extensions.

## Evidence boundary for the Xtream 404

The supplied reference captures show successful API detail responses and movie requests with the TiviMate 5.3.3 media User-Agent, identity transfer encoding and ICY metadata header. The captured movie route receives an HTTP 302 to a media host; the redirected route returns Matroska media, with HTTP 200 and HTTP 206 range responses.

In the inspected `get_vod_info` examples, the returned `movie_data.stream_id` matched the requested `vod_id` (9/9 in one capture, 2/2 in the other), and `direct_source` was empty for all 11 inspected movie-detail responses. The provider extension was `mkv`. This means the 0.10.79 authoritative-ID refresh is defensive and will not change the URL for those same captured items if the failing account response returns the same values. It corrects cases where the provider detail response supplies a different valid media ID or extension, but **the user's reported 404 is not certified resolved until the same failing title is retested with 0.10.79**. If the refreshed URL is identical and still receives 404, the remaining cause may be source host/port/base path, URL encoding, or provider-side routing/authorization; the next useful evidence is the sanitized status/redirect result, not another guessed extension.

No raw PCAP, provider URL, username, password, cookie, token or signed media URL is included in this source ZIP.

## Known behaviour not changed / not claimed

- Stalker playback and downloaded-subtitle overlay logic were not changed by the Xtream recovery patch. The user's successful Stalker 4K and subtitle tests remain the preservation baseline; real device retesting is still required.
- The Android player still has separate internal Activities for LibVLC and Media3. The engine choice is automatic and names are not exposed, but the control layouts are not yet a fully unified single-UI/single-surface implementation.
- MuMu's virtual HEVC decoder failures do not prove whether the same stream decodes on a physical Samsung S25. Actual 4K frame-rate, hardware codec selection, grey-screen behaviour and background playback require device testing.

## Android release gates not executed here

| Required task | Status | Reason |
|---|---|---|
| Windows 12-stage PowerShell preflight | Not run | Windows PowerShell is unavailable in this Linux authoring environment |
| `:app:compileDebugKotlin` | Not run | No Android SDK Platform 36 / Android Gradle environment configured |
| `:app:testDebugUnitTest` | Not run | Same environment limitation |
| `:app:lintDebug` | Not run | No official Android Lint result exists here |
| `:app:assembleDebug` | Not run | No APK was generated here |
| Install / upgrade install on Samsung S25 | Not run | Physical device not connected to this environment |
| Live Xtream 404 playback/download retest | Not run | No live provider requests made from this environment |
| Background playback / notification / screen-off test by category | Not run | Requires Android device runtime |

The project retains the fixed release toolchain: JDK 17, Gradle wrapper 8.11.1, AGP 8.10.1, Kotlin Gradle Plugin 2.2.21, compileSdk 36, targetSdk 34, minSdk 29, Media3 modules aligned at 1.5.1, LibVLC 3.7.7. The `BUILD-IPTV-PLAYER-WINDOWS.bat` script runs the user-side PowerShell checks plus Kotlin compile, Android unit tests, Android Lint and APK assembly; it deletes any stale APK before the build and deletes the generated APK if a required stage fails.

**Release state: source candidate with source/JVM regression checks passed; Android build and device/provider acceptance pending.**

# AUREA IPTV Player 0.10.80 R2 — validation report

## Source baseline and release identity

- Based on the user-supplied and user-tested AUREA 0.10.79 source archive.
- Application release identity: versionName `0.10.80`, versionCode `171`.
- Toolchain retained: Gradle wrapper 8.11.1, Android Gradle Plugin 8.10.1, Kotlin Gradle Plugin 2.2.21, compileSdk 36, targetSdk 34, minSdk 29, JVM target 17, Media3 1.5.1 and LibVLC 3.7.7.
- R1 corrected Windows stage [7/12]. R2 adds the missing `android.widget.TextView` import exposed by the user's actual Windows Kotlin compilation and guards it in stage [7/12]. The Android app version remains 0.10.80 / 171.

## Stage [7/12] false-failure root cause and correction

The previous ZIP contained an obsolete PowerShell condition requiring `Range: bytes=$previousBytes-` and an unconditional `If-Range` validator. That contradicted the new overlap strategy, which deliberately starts at `previousBytes - overlapBytes` when no stable validator exists. The same script also expected the former “Background transparency” label and referenced `$mobilePlayer` without first loading the source file.

R1 corrects the gate to validate the actual implementation: planned Range start, conditional If-Range, valid 206 range window, overlap comparison before append, protected HTTP 200 full-response reconciliation, accurate “Background opacity” label and an explicitly loaded MobilePlayerActivity source. A dedicated Python regression test now guards these exact issues.

## Checks rerun for R1 in the authoring environment

- Windows stage [7/12] preflight consistency contract: 9/9 passed.
- 0.10.80 download-resume, HEVC, player-handoff and subtitle-appearance feature contract: 21/21 passed.
- Automatic player-management regression contract: 28/28 passed.
- LibVLC 3.7.7 / API 36 compatibility contract: 19/19 passed.
- Previously fixed Kotlin compiler-error contract: 9/9 passed.
- Player performance and per-category background isolation contract: 25/25 passed.
- Xtream media-location and GPTv50 category-background contract: 15/15 passed.
- Build-gate completeness check passed (102 CI-local Python/shell references and four PowerShell release identity gates).
- Windows script encoding check passed (20 PowerShell/CMD scripts are ASCII-only).
- Gradle/build configuration check passed for the pinned toolchain, dependency alignment, LibVLC notices and release identity.
- Progressive resume policy Kotlin/JVM runner passed, including validator mode, no-validator overlap planning and byte comparison.
- Download User-Agent policy Kotlin/JVM runner passed.
- Playback network policy, IPTV request-profile and downloaded-subtitle parser Kotlin/JVM runners passed when rerun individually.
- All 32 Android XML resource and manifest files parsed successfully.
- The new preflight consistency test is included in the R1 project so the obsolete checks cannot silently return.

A broad sweep of all `tests/check-*.py` scripts was attempted but exceeded the container's command time limit. It is not counted as a full-suite pass. A subsequent combined Kotlin/JVM runner command also timed out after the progressive-resume and Download User-Agent runners had passed; later runners in that chain are not counted as passed here.

## Checks not run — do not interpret this report as a clean Android build

- `:app:compileDebugKotlin`, Android unit tests, Android Lint and `assembleDebug` were **not executed**. The container has no Android SDK Platform 36 configured. The Gradle wrapper attempted to download Gradle 8.11.1 but could not resolve `services.gradle.org` in this network-restricted environment.
- Windows PowerShell preflight and the 12-stage Windows batch were **not executed** because Windows PowerShell is unavailable in this environment. The corrected stage [7/12] logic passed the dedicated source-contract test, but actual PowerShell execution on Windows remains required.
- No APK was built or certified.
- No on-device Samsung S25 playback, codec, subtitle visual or real-provider/CDN range-resume test was possible here.

## Device/provider verification still required

1. On the Samsung S25, retry an interrupted progressive movie download with no ETag/Last-Modified. A verified overlap resume should log `RANGE_RESUME_ACCEPTED_OVERLAP_VERIFIED` and continue from the retained byte count without restarting from zero.
2. If the CDN ignores Range or returns a changed/mismatching object, AUREA should preserve the existing partial until full-response prefix verification completes.
3. Test HEVC Main10 3840x1600 and 3840x2160, plus AVC 1080p/4K. Export diagnostics and inspect `HEVC_DECODER_INVENTORY`, selected decoder, startup time, buffering and dropped frames. Decoder ranking cannot guarantee that the handset exposes a usable hardware Main10 decoder.
4. Check subtitle size, each background colour and opacity from 0% to 100% for embedded, imported and downloaded subtitles in both playback paths. Defaults should display white, shadowed, bottom-positioned text with no solid black background.
5. Verify position, speed, audio and subtitle selection during engine handoff. Tracks are restored only when a matching destination track is exposed.

Do not install or distribute an APK unless the complete Windows release gate succeeds.


## R2 correction from user's actual Windows Gradle output

The user's `:app:compileDebugKotlin` output identified a genuine missing import in `ui/MobileSettingsActivity.kt`: `TextView` was referenced for the font-size button list and subtitle background-colour swatches but `android.widget.TextView` was not imported. The unresolved `TextView` caused the subsequent member-resolution and lambda-inference errors. R2 adds that import and adds a permanent four-point Python source regression plus a direct PowerShell stage [7/12] import assertion.

The authoring container still does not have Windows PowerShell or Android SDK Platform 36 and cannot execute the Windows release gate. Therefore this patch is a targeted source correction, **not proof that `compileDebugKotlin`, Android Lint or APK assembly passes**. The user must rerun the full Windows build script; any further compiler diagnostics must be fixed before declaring the release clean.


## R2 targeted regression results

- New `check-0.10.80-kotlin-imports.py`: 4/4 passed. Confirms `MobileSettingsActivity.kt` imports `android.widget.TextView`, uses it for both subtitle controls, and matches the declared `MobileUi.button` return type.
- Updated Windows stage [7/12] phone preflight source contract: 21/21 passed, including a direct missing-TextView-import rejection and existence of the permanent compiler-import regression.
- 0.10.80 download-resume / HEVC / player-handoff / subtitle feature contract: 21/21 passed.
- Previously fixed Kotlin compile contract: 9/9 passed.
- LibVLC 3.7.7 / Android API 36 compatibility contract: 19/19 passed.
- Automatic player management contract: 28/28 passed.
- Playback performance / category background isolation contract: 25/25 passed.
- Xtream media-location recovery and category background contract: 15/15 passed.

These are source-contract and Kotlin/JVM test results only. They do not substitute for compiling the Android app against the Android SDK. In particular, the actual Windows compiler failure has been patched at its root import; this environment cannot rerun the user's Windows Gradle command.


## R3 subtitle Media3 Lint and Windows path correction

The R2 Windows Lint report contained eight `UnsafeOptInUsageError` errors in `SubtitleAppearance.kt`, caused by use of Media3 `SubtitleView` / caption APIs without the AndroidX opt-in marker. R3 explicitly imports `androidx.annotation.OptIn` and `androidx.media3.common.util.UnstableApi`, then scopes `@OptIn(UnstableApi::class)` to `SubtitleAppearanceSettings.applyTo`. No Lint suppression, baseline, or disabled-Lint workaround was added.

The user also reported that the subtitle opt-in PowerShell check stopped at `Test-Path` with `Illegal characters in path`. R3 replaces that helper with canonical project-root resolution, a fixed relative Kotlin source path, `[System.IO.File]::Exists` and `[System.IO.File]::ReadAllText`. Stage [7/12] now runs this helper and retains the existing complete phone-feature preflight.

### R3 checks run in the packaging environment

- SubtitleAppearance AndroidX Media3 opt-in test: 7/7 passed.
- 0.10.80 download-resume / HEVC / player handoff / subtitle feature contract: 21/21 passed.
- 0.10.80 TextView Kotlin compiler-import regression: 4/4 passed.
- 0.10.80 Windows phone-preflight source contract: 25/25 passed.
- Carried-forward Media3 AndroidX opt-in regression: passed; all checked `@OptIn(UnstableApi::class)` call sites import `androidx.annotation.OptIn`.
- Earlier eight-call-site Media3 Lint regression: passed; no suppression or baseline bypass.
- Kotlin compile-fix and source-encoding/BOM regressions: passed.
- Gradle / Kotlin / JDK / API 36 / LibVLC / Media3 dependency configuration: passed.
- Windows PowerShell/CMD ASCII encoding audit: 21/21 scripts passed.
- Build-gate completeness: 103 CI-local Python/shell references and four Windows release-identity gates passed.
- 0.10.80 playback performance/background, player-management, LibVLC fallback, offline-download, Xtream location-recovery and prior preflight contracts passed in the targeted source audit.

### Not run in this environment

This container has no Windows PowerShell and no Android SDK Platform 36 configured. Therefore the Windows 12-stage batch, Android `:app:compileDebugKotlin`, `:app:testDebugUnitTest`, `:app:lintDebug` and `:app:assembleDebug` were not executed here. These source/preflight checks do not certify an Android build or an APK. The Windows build script remains the authoritative final gate. No APK is included.

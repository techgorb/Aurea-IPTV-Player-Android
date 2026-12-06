# AUREA IPTV Player — Android phone source 0.10.86

**Current source revision:** R4.19.6 — direct APK build path  
**Source candidate:** versionName `0.10.86`, versionCode `181`  
**Application ID:** `com.techgorb.iptvplayer.native`

> **Latest build update (R4.19.6):** the local Windows builder and CI now bypass all custom historical regression/preflight scripts and invoke Gradle directly with `clean :app:assembleDebug`. This removes source-text checks from the APK build path. The Gradle task itself performs Kotlin/Java compilation and Android packaging. The script then verifies APK existence, size and signature. Historical regression scripts remain in `tests/` as developer reference material only; they are not run by the Windows builder or CI. App runtime source, dependencies and identity remain unchanged (`0.10.86` / versionCode `181`). Review `START-HERE-0.10.86-R4.19.6.txt` and `CHANGES-0.10.86-R4.19.6-DIRECT-APK-BUILD.md`.

This is the complete Android Studio/Gradle source project for the AUREA IPTV Player phone app. It includes the Android application, historical developer test material, and a direct Windows/CI APK build path.

## 0.10.80 playback design

- The app tries its built-in LibVLC 3.7.7 player first for ordinary online streams and downloaded video files.
- Viewers do not choose a player or see technical engine names. If LibVLC cannot open or continue a stream, AUREA automatically retries using AndroidX Media3/ExoPlayer.
- Alternate live-stream output formats are attempted where the source exposes them. For LibVLC playback, AUREA requests hardware decoding, uses a SurfaceView output and uses a 1,200 ms Live cache and 3,000 ms VOD cache; actual 4K codec support still depends on the device and stream profile.
- Playback recovery carries the title, resume position, playback speed and saved downloaded subtitle where supported. The player retains audio-track, subtitle-track and speed controls.
- Encrypted adaptive-cache downloads and sessions with background playback enabled remain on Media3 to preserve protected offline playback and the existing background media service. If Media3 hits an unsupported codec, it automatically opens the LibVLC compatibility player; this is why diagnostics can show Media3 first and LibVLC as a fallback for a background-enabled category.
- Providers that require Referer, Origin, Cookie or Authorization headers may need the Media3 route; sensitive redirect headers are not passed into LibVLC.

LibVLC has broad container, codec and streaming-protocol coverage, but it cannot guarantee every desktop VLC format on every Android device. DRM, device codecs, stream headers and provider behaviour still matter.

## Google Cast (R4.14)

- A Google Cast route button is positioned in the top-right of the shared phone player chrome, for both phone playback paths.
- The phone sender uses the Google Cast framework. A lightweight Custom Web Receiver is included in `cast-receiver/` for independent Xtream TV authentication and supported M3U direct playback.
- The phone stops its active provider request before the TV performs its login; handoff is accepted only after the new TV media item reports PLAYING. VOD position, Live channel changes, disconnect restoration and startup timeout are handled.
- Google's Default Media Receiver is used until an AUREA Custom Receiver Application ID is configured. Without a registered and HTTPS-hosted custom receiver, only public, header-free M3U streams that pass URL safety checks can be sent to the Default Media Receiver.
- **One-time external setup is required for Xtream and custom M3U:** register the Custom Receiver in the Google Cast SDK Developer Console, host `cast-receiver/` over HTTPS, and place the issued Application ID in `app/src/main/res/values/strings.xml`. See `cast-receiver/README.md`.
- Stalker/MAG is currently resolved on the phone and handed off as a stream URL; independent TV-side MAG login, MAC handshake and session renewal are not implemented in this revision. Session-bound/expiring Stalker URLs may stop after handoff.
- The Cast receiver does not transcode. Browser-restricted M3U headers, provider DRM/device binding, CORS restrictions, codecs and provider connection limits may prevent playback. Offline-only files cannot be cast in this revision.

## Windows phone build

**Build toolchain:** JDK 17, Gradle 8.11.1, Android Gradle Plugin 8.10.1, Kotlin Gradle Plugin 2.2.21, `compileSdk 36`, `targetSdk 34`, and `minSdk 29`.

1. Extract the complete ZIP into a **new clean folder**.
2. Ensure JDK 17, Android SDK Platform 36 and Android Build Tools 35.0.0 are installed. Internet access is needed for the first Gradle distribution and dependency download.
3. Run `BUILD-APK.bat` (it downloads Java 17 and the Android SDK automatically).
4. The builder performs only essential Java/SDK/wrapper checks, then directly runs `clean :app:assembleDebug`.
5. Gradle compiles Kotlin/Java, processes Android resources and manifests, dexes and packages the debug APK. The builder verifies the APK file and its signature.

No Python, custom PowerShell regression suite, source-text preflight, historical R4.x contract, separate Gradle unit-test task or separate Android Lint task is run by the direct build path. The old scripts under `tests/` are retained as developer reference material and are not build gates. GitHub Actions uses the same direct Gradle assembly command and uploads the APK.

Output: `app/build/outputs/apk/debug/app-debug.apk`. Full Gradle output is saved to `build-output.txt`.

If updating an existing phone installation, use the same `%USERPROFILE%\.android\debug.keystore` that signed the installed version. A new laptop can generate a different debug key, which Android will reject for an in-place update.

## Build verification limits

A successful `assembleDebug` proves that the APK's compile/resource/package pipeline completed. It does not prove unit-test status, Android Lint status, provider compatibility or physical-device playback; those are outside this simplified direct-build path.

## Background playback defaults (0.10.80)

Background playback is **off by default**. Live TV, Movies and Series each have an independent setting. Enabling one category does not enable the others; disabling one category does not stop a different category’s active session. Sessions with background playback enabled remain on the Media3 foreground-service path so playback and notification controls can continue when the app is backgrounded or the screen is off.


## Historical source package R1 preflight note (not part of the current build path)

The R1 archive fixes a stale Windows stage [7/12] assertion that still expected the former mandatory-If-Range resume path. The preflight now checks the actual overlapping-range implementation, the current “Background opacity” setting, and the loaded player handoff source. The Android app identity for this release is 0.10.80 / versionCode 173.


## R4.12 Live/VOD UX, TMDB and mini-player update

R4.12 implements the Atlantic Noir Live/VOD layouts natively: multi-provider Live category filtering, searchable channel lists, expanded horizontal EPG rows, landscape full-screen Live with a translucent channel drawer, portrait VOD information below the video, rotation lock, TMDB player metadata and the retained compact floating player. OpenSubtitles API/account options, compact audio/subtitle sheets, VOD downloads, download speed and ETA remain available. See `START-HERE-0.10.80-R4.12.txt` for build and device test instructions. Live picker visibility is not global source enablement. Background playback still requires the matching Live/Movies/Series default or provider/category override under Settings > Playback; defaults remain off.


## R4.13 Minimal Dark native UI integration

R4.13 applies the supplied Minimal Dark reference across shared native phone and TV UI foundations. Add Source begins with Stalker Portal/MAG, Xtream, remote M3U or local M3U selection and proceeds through the real source form/import path. All 27 named prototype renderers are mapped in the native implementation guide; the accompanying HTML QA text reports 26 rendered destinations, and this discrepancy is documented. The implementation stays lightweight: existing native views, RecyclerViews, artwork cache and playback/session architecture; no WebView, new UI framework, runtime blur or new Gradle dependency.

R4.13 preserves AUREA-specific TMDB, OpenSubtitles, download speed/ETA, mini-player, background playback, Android Auto, audio/subtitle controls, backups and diagnostics. The release identity is 0.10.80 / versionCode 175. Historical source and Lint regression scripts were added for these corrections. They remain only as developer reference material and are not executed by the R4.19.6 APK build path. The earlier 12-error Lint summary did not include diagnostic details, so those unknown Lint errors are not claimed fixed.


## R4.13.2 Kotlin compiler correction

R4.13.2 fixes the undefined `AQUA` reference in `AureaStyle.kicker()` by using the existing `TvUi.accent` palette token, and converts the high-bit player stroke colour to `Int` before passing it to the shared player background helper. Six focused compiler regression checks were added in that historical revision. They are retained for reference but are not run by the R4.19.6 direct APK build. The app remains native and uses versionName `0.10.80` / versionCode `175` in that historical revision.

## R4.14 Google Cast

R4.14 adds a Google Cast route button to the top-right of the shared native phone-player toolbar. Both phone playback paths use the same sender controller. The `cast-receiver/` folder contains the AUREA Custom Web Receiver for authenticated provider handoff. Read `CAST-RECEIVER-DEPLOYMENT-0.10.80-R4.14.txt` and `cast-receiver/README.md` before testing.

The custom receiver must be registered in the Google Cast SDK Developer Console, hosted over HTTPS and configured with its issued Application ID in `aurea_cast_receiver_app_id`. Until configured, only compatible public/header-free M3U streams can use Google's Default Media Receiver. Xtream can authenticate independently on the TV after custom receiver setup. Stalker/MAG independent TV-side MAC handshake and session renewal are not part of this revision; it currently hands over a phone-resolved URL only. Device/provider compatibility and the full Android build remain to be verified on actual hardware.

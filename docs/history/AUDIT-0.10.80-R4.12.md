# AUREA IPTV Player — R4.12 source audit

## Release scope

This source builds on R4.10 Atlantic Noir and subsequent R4.11/R4.9.3 integration work. It changes the native phone Live/VOD interaction model and repairs integration gaps while retaining AUREA-specific playback, metadata, subtitles and downloads.

## Live TV

- Multi-source entry uses all globally enabled providers; no single-source chooser is shown when several are configured.
- Live-only visibility is persisted independently from the global source enabled state.
- Provider categories remain keyed by source ID; equal category names from different providers are not merged.
- The picker offers All and provider checkboxes, then provider-specific categories. Channel search is above it.
- Selected channel plays in the top preview. Its row expands its own horizontal guide rail.
- Landscape video is full screen; a translucent left drawer contains search, source/category selector and channel list.
- Full-screen transfer reuses the existing player and channel session; it does not intentionally create a second stream.
- Background URL resolution is independent of the Activity lifecycle for categories eligible for background play.

## VOD and player controls

- Portrait video stays above its information panel; landscape is full screen. Rotation lock is available.
- TMDB metadata is supplementary to provider metadata and only shown for a confident title match.
- Audio and subtitle controls use the existing compact shared action sheet; this update does not create full-screen track panels.
- OpenSubtitles API/account options, credential storage, search and download remain.
- The shared mini-player works from the same playback runtime for Live and VOD, including a connecting state while an eligible stream resolves.

## Other retained features

- WorkManager-backed offline VOD downloads and offline playback.
- Download speed and remaining-time indicators.
- Subtitle appearance/synchronization controls.
- Category-specific background playback policy, Android Auto media browsing/transport and optional one-shot auto-next.
- Atlantic Noir design reference assets under `docs/design/`.

## Known limits

- No Android SDK/Windows PowerShell is available in the build environment used to create this archive. Real Gradle type compile, official Android Lint, APK assembly and Android device tests are unverified.
- Foreground service start result means the request passed source/category eligibility and Android accepted the start request API call. It is not a device-level guarantee of background survival.
- Background playback defaults remain OFF to preserve the existing setting; user must enable the Live/Movie/Series default or a category override.
- Provider playback still depends on provider URL availability, authentication, HTTP policy, codec support, Android foreground-service policy and device battery restrictions.

## Policy / security audit

- No global lint suppression, Lint baseline, `abortOnError=false`, or project-wide Media3 opt-in was introduced by R4.12.
- Windows build gate remains 12 stages with Kotlin compilation, unit tests, official Lint and APK assembly required.
- Existing credential-safe diagnostic redaction and Windows script ASCII constraints remain guarded by regression checks.

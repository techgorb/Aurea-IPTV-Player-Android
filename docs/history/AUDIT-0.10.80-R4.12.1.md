# R4.12.1 source audit

- Base: complete R4.12 source archive.
- App identity: versionName `0.10.80`, versionCode `174`.
- Changes are limited to the four Kotlin compiler diagnostics in the user's R4.12 build log, their regression guards, current release identity assertions, and release documentation.
- Windows stage [7/12] executes the new PowerShell regression check before Android build stages.
- GitHub Actions executes the matching Python regression check.
- R4.12 feature-preservation contract remains intact: Live multi-source visibility/category browsing, guide rail, VOD portrait/landscape UX, floating player/background handoff, TMDB, OpenSubtitles, compact audio/subtitle controls, downloads, measured speed and ETA.
- No project-wide lint suppression, lint baseline, or disabled lint error gate was added.

## Build truth

Only source-level checks were executed in this environment. Android Gradle compilation, official Lint, APK assembly, install and physical-device playback remain unverified and must be performed on the user's Windows Android SDK environment.

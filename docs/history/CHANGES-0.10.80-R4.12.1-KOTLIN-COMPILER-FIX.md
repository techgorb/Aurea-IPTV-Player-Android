# AUREA R4.12.1 — Kotlin compiler fixes

This maintenance release addresses the four compiler diagnostics in the user's R4.12 Windows Gradle log.

- `MobileLiveActivity.kt`: invoke `categoryButtonLabel()` when building the accessibility description.
- `MobileLiveActivity.kt`: use `FrameLayout.LayoutParams` for the direct child of the category-menu `ScrollView`.
- `MobilePlayerActivity.kt`: use `FrameLayout.LayoutParams` for the direct child of the VOD information `ScrollView`.
- `TvUi.kt`: qualify the palette member as `TvUi.accent` inside the artwork placeholder builder.
- Added Python and PowerShell regression checks and wired them into CI and Windows stage [7/12].
- Incremented Android versionCode from 173 to 174. Version name remains 0.10.80.

No broad warning suppression, Lint baseline, or `abortOnError` change was introduced. The original R4.12 features and settings remain in the source.

## Verification boundary

The targeted source regression checks pass. This environment does not provide the user's Windows Android SDK/Gradle setup; a real Android Gradle compile, official Lint run, and APK assembly must still be performed on Windows.

# R4.13 validation report

## Source-level checks executed

| Check | Result |
|---|---:|
| R4.13 native Minimal Dark/UI/source onboarding contract | 26/26 |
| R4.10 shared theme compatibility guard | 24/24 |
| R4.12.1 reported Kotlin-fix guard | 4/4 |
| R4.12 player/background/TMDB/feature preservation | 29/29 |
| R4.11 Live/VOD UX and background ownership | 28/28 |
| R4.9.3 known Android Lint blocker guards | 10/10 |
| R4.9.2 previous compiler regression guards | 12/12 |
| Shared OTT/player/gesture/resource contracts | 70/70 |
| Navigation/player/dialog historical contracts | 21/21 |
| R4.8 shared player, subtitle, rotation and Settings regression | 39/39 |
| Reported historical compiler issue set | 7/7 |
| User-build compiler regression set | 8/8 |
| Phone dialog/source hardening | Passed |
| Categorized mobile Settings/subtitle regression | Passed |
| Reported Kotlin compile-error regression file | 7/7 |
| User-build compiler regression file | 8/8 |
| Phone preflight contract | 58/58 |
| Final UI resource/navigation preflight | Passed: 65 Kotlin UI files, 23 drawables and XML/manifest links |
| Native structure checks | Passed |
| Gradle configuration contract | Passed: pinned AGP/Kotlin/Media3/LibVLC settings and internal import/structure checks |
| Build gate completeness | Passed: 119 CI-local references and four PowerShell release identity gates |
| Windows script encoding | Passed: 28 PowerShell/CMD scripts ASCII-only |
| Mobile release / OpenSubtitles source audit | Passed |

## What these tests establish

They verify source contracts, the four known R4.12 Kotlin corrections, a newly detected source-screen import, feature-preservation hooks, design-token consistency, HTML-to-native route mapping, no WebView introduction, required release gates and permanent known Lint/compiler regression checks.

They do not establish that Android's Kotlin compiler resolves every symbol/overload against the real Android/Media3 classpath, that Android Lint is clean, or that the built APK renders every device state correctly.

## Android build status

**Not run here.** This environment does not have `ANDROID_HOME` / `ANDROID_SDK_ROOT`, and the Gradle distribution could not be fetched in the isolated execution environment. Therefore no claim is made that R4.13 passed `compileDebugKotlin`, `testDebugUnitTest`, `lintDebug` or `assembleDebug`.

The Windows 12-stage batch retains the clean Gradle release gate and executes:
- `:app:compileDebugKotlin`
- `:app:testDebugUnitTest`
- `:app:lintDebug`
- `:app:assembleDebug`

It deletes the output APK on any failure and copies the complete Lint text report when Gradle produces one. Do not install unless the final output says `BUILD SUCCESSFUL`.

## Outstanding Lint evidence

The earlier R4.9.2 Lint text excerpt showed a summary of `12 errors, 501 warnings` but contained warning entries, not the 12 actual error diagnostics. The latest R4.12 build output failed at `:app:compileDebugKotlin`, before a Lint report was generated. The known Lint fixes are retained and regression-checked, but the 12 unidentified earlier diagnostics cannot be responsibly declared fixed without the complete `lint-results-debug.txt`.

## Outstanding native QA

- Screenshots and touch interaction review for every native destination, dialog, popup and submenu on phone.
- Rotation/player ownership testing on a physical phone.
- TV D-pad/focus order and dialog testing on Android TV.
- Live background playback, VOD mini-player and Android Auto testing on device.
- Actual TMDB matching and OpenSubtitles requests using configured credentials.

# R4.12.1 validation report

## User-reported Windows failure addressed

The supplied R4.12 build log reached `:app:compileDebugKotlin` and failed with four diagnostics:

1. `MobileLiveActivity.kt:346:86` — `categoryButtonLabel()` invocation expected.
2. `MobileLiveActivity.kt:484:56` — unresolved `LayoutParams`.
3. `MobilePlayerActivity.kt:235:74` — unresolved `LayoutParams`.
4. `TvUi.kt:265:26` — unresolved `accent`.

Corrections in this package:

- Invoke `categoryButtonLabel()` in the content description interpolation.
- Use `android.widget.FrameLayout.LayoutParams` for the Live category menu ScrollView's direct child.
- Use `android.widget.FrameLayout.LayoutParams` for the VOD info ScrollView's direct child.
- Qualify the TV palette property as `TvUi.accent`.

## Checks executed in this environment

- R4.12.1 targeted Kotlin compiler regression contract: **4/4 passed**.
- R4.12 feature-preservation contract: **29/29 passed**.
- R4.11 Live/VOD UX and background integration contract: **28/28 passed**.
- R4.10 Atlantic Noir design contract: **26/26 passed**.
- R4.9.3 Lint-fix contract: **10/10 passed**.
- R4.9.2 compiler-fix contract: **12/12 passed**.
- R4.77 historical compiler regression contract: **9/9 passed**.
- Build-gate completeness: **118 references checked; 4 PowerShell identity gates aligned**.
- Gradle configuration and dependency contract: **passed**.
- Windows script encoding: **27 scripts ASCII-only; passed**.
- Mobile release source audit: **passed**.

The Python syntax compilation sweep and the above targeted tests passed. A broader all-tests invocation exceeded the available execution window and is not reported as passed.

## Not verified here

No Android SDK/NDK + Gradle Android build was run in this environment. Therefore this report does **not** claim Kotlin Android type compilation, official Android Lint success, APK assembly, installation, or device/runtime playback. Run `BUILD-IPTV-PLAYER-WINDOWS.bat` on the user's Windows setup. Install only if all 12 stages report `BUILD SUCCESSFUL`.

No Lint baseline, broad `tools:ignore`, or `abortOnError=false` change was introduced.

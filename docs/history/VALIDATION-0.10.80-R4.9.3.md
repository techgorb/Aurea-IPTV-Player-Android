# AUREA IPTV Player 0.10.80 R4.9.3 — validation report

## Release identity

- `versionName`: `0.10.80`
- `versionCode`: `171`
- Media3: `1.5.1`
- LibVLC: `3.7.7`
- No Gradle dependency upgrade or database migration.

## Checks completed in the authoring environment

- **R4.9.3 Lint-blocker regression contract: 10/10 passed.** Checks the Android
  Auto search action on the correct service, valid `SessionError` constant,
  scoped AndroidX opt-ins, continued Lint enforcement, and Windows/CI wiring.
- **R4.9.2 Kotlin compiler regression contract: 12/12 passed.** All previously
  corrected Kotlin/API errors remain guarded.
- **R4.9.1 stage-7/source alignment contract passed.** The carried-forward
  compile guard remains connected to Windows stage `[7/12]` and CI.
- **Phone preflight contract: 58/58 passed.**
- Gradle/Kotlin/JDK/Media3 configuration audit passed.
- CI build-gate completeness audit passed (114 referenced CI-local Python/shell
  files found).
- The full mobile release source audit passed; it explicitly marks Android Gradle
  compilation, APK generation/install, runtime rendering and device testing as
  not verified.
- Existing background playback, Android Auto browse/transport, category policy,
  auto-next and subtitle opt-in regression contracts passed.
- Existing source encoding check passed for 172 Android source/resource files.
- Android manifest XML parsed successfully.
- Windows batch and new PowerShell guard are ASCII-only; the batch retains CRLF
  line endings and all 12 stages.
- No `abortOnError=false`, Lint baseline or project-wide opt-in suppression.

## Supplied R4.9.2 Lint errors and corresponding changes

| Lint issue | Reported location | R4.9.3 source change |
|---|---|---|
| `MissingIntentFilterForMediaSearch` | `AndroidManifest.xml` media service | Added `android.media.action.MEDIA_PLAY_FROM_SEARCH` to the existing `PlaybackKeepAliveService` filter |
| `WrongConstant` | `PlaybackKeepAliveService.kt:97` | Uses `SessionError.ERROR_BAD_VALUE` with `LibraryResult.ofError()` |
| `UnsafeOptInUsageError` (10 diagnostics) | `MobileNavigation.kt:212`; `MobileSettingsActivity.kt:761, 836, 853, 857` | Added explicit AndroidX `@OptIn(UnstableApi::class)` on the two calling declarations |

The supplied report also lists **501 warnings**. Those warnings were not silently
reclassified or suppressed. R4.9.3 targets only the 12 error diagnostics.

## Not verified in this environment

- R4.9.3 `:app:compileDebugKotlin` on the Android Gradle toolchain.
- `:app:testDebugUnitTest`.
- R4.9.3 `:app:lintDebug` and confirmation that the error count is zero.
- `:app:assembleDebug`, APK signing or installation.
- Windows PowerShell 5.1 execution of the 12-stage batch.
- Samsung S25 runtime, Android Auto head-unit/voice-search behaviour, and live
  provider background playback.

The supplied R4.9.2 build output establishes that Kotlin compilation completed
before that revision failed at Lint. It does not establish that R4.9.3 compiles
or passes Lint. This container has Java 21, but not Android SDK Platform 36,
Gradle or Windows PowerShell. Static checks do not replace the Windows Android
Gradle release gate. Install only if the new candidate finishes with
`BUILD SUCCESSFUL`.

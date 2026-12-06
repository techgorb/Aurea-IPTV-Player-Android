# R4.15 source validation - 0.10.81 (176)

## Checks run in the authoring environment

- Xtream server-info/host/protocol/port policy tests: PASS (including HTTPS
  downgrade protection and invalid endpoint fallback).
- Xtream provider direct-source policy tests: PASS (absolute and relative URL,
  non-HTTP rejection, HTTPS-to-HTTP downgrade rejection).
- R4.15 Xtream server-resolution regression contract: 12/12 PASS.
- R4.15 Cast VOD handoff regression contract: 22/22 PASS.
- R4.14 Cast sender/receiver regression contract: 34/34 PASS.
- R4.13.2 Kotlin compiler regression contract: 6/6 PASS.
- R4.11 Live/VOD UX integration contract: 28/28 PASS.
- R4.12 feature-preservation contract: 29/29 PASS.
- Android source/resource/navigation/mobile release audits: PASS for their
  documented static/source contracts.
- Custom receiver JavaScript syntax check (`node --check`): PASS.
- Kotlin PSI syntax parse: 230 Kotlin files, zero syntax errors. This is a syntax-only check, not Android type compilation.
- Windows PowerShell/CMD encoding audit: PASS; scripts remain ASCII-only.
- GitHub Actions local-path and Windows release-identity completeness audit:
  PASS; 123 CI-local Python/shell references were found and verified.

## Not run / not verified

- A full all-historical-Python-test sweep did not finish within the available
  execution window; it is not reported as passing.
- Android Gradle `compileDebugKotlin` / `compileDebugJavaWithJavac`.
- Android unit-test Gradle tasks.
- Official `:app:lintDebug`.
- `:app:assembleDebug`, APK signing, installation or runtime smoke test.
- Windows PowerShell 5.1 execution of the complete 12-stage batch.
- Real provider testing for Xtream server_info/direct_source behaviour.
- Real Chromecast playback, CORS, downloaded-file codec compatibility or
  handoff/recovery on a physical Samsung phone and Cast display.

The environment did not have Android SDK Platform 36, `ANDROID_HOME` /
`ANDROID_SDK_ROOT`, Windows PowerShell or a configured Android Gradle build
runtime. Source assertions and pure Kotlin policy tests are not an Android
compile, lint run, APK build or device test. The included Windows build remains
mandatory; install only after it prints `BUILD SUCCESSFUL`.

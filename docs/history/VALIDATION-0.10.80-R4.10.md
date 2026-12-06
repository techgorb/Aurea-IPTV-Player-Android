# AUREA IPTV Player 0.10.80 R4.10 — validation report

## Release identity

- `versionName`: `0.10.80`
- `versionCode`: `171`
- Media3: `1.5.1`
- LibVLC: `3.7.7`
- No database migration or dependency upgrade in this UI revision.

## Checks completed in this authoring environment

- **Atlantic Noir UI regression contract: 26/26 passed.** Shared phone/TV
  palette, primary actions, navigation, dialogs, dropdowns, player chrome,
  Live portrait/landscape geometry, XML resources, release identity, docs and
  CI/Windows gate integration are checked.
- **Native OTT UI / unified player contract: 70/70 passed.** Updated legacy
  palette expectations to the reviewed Atlantic Noir palette; preserved shared
  player chrome, playback engine policy, gestures, track selection and source
  contracts.
- **R4.9.3 Lint blocker guard: 10/10 passed.**
- **R4.9.2 Kotlin compiler regression guard: 12/12 passed.**
- **R4.9 background playback / Android Auto / auto-next contract passed.**
- **R4.8 player UX contract passed.**
- Gradle / JDK / Media3 configuration audit passed.
- CI-local build-gate completeness audit passed.
- Windows script encoding check passed; Windows scripts remain ASCII-only.
- Native structure and XML resource checks passed.
- Final UI contract, phone UX, unified catalogue navigation, universal source
  search, mobile OTT integration, mobile continuity, deep security regressions
  and category/IME regression checks passed.
- New Atlantic Noir docs and reference assets are included under `docs/design/`.
- The reviewed HTML prototype is documentation only; it is not in app runtime
  assets and is not loaded in a WebView.

## Tests run are source-level checks

The checks above are source/preflight contracts and static XML/resource
validation. They do not establish a successful Android build or working runtime.
The source package's Android build and runtime results remain unverified here.

## Not verified in this environment

- Android Gradle `:app:compileDebugKotlin`.
- Android unit-test Gradle task.
- Official Android `:app:lintDebug`.
- Debug APK assembly, signing or installation.
- Windows PowerShell 5.1 execution of the 12-stage build script.
- Native device rendering, touch gestures, Android TV D-pad focus, physical
  remote behaviour, Android Auto head-unit/voice-search behaviour and Samsung
  S25 runtime.

This environment has Java 21 but does not have Android SDK Platform 36, a Gradle
installation or Windows PowerShell. Run `BUILD-IPTV-PLAYER-WINDOWS.bat` on the
Windows build machine. Install only if it finishes with `BUILD SUCCESSFUL`.

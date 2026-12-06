# AUREA 0.10.80 — R4.14 validation report

Date: 27 November 2026

## Source-level checks

- New Cast sender/receiver regression contract: 34/34 passed (including sender/receiver credential-size bounds).
- Kotlin PSI syntax parser: 141 app Kotlin files, 0 parser issues (run after the final Cast source edits).
- JavaScript receiver syntax check (`node --check`): passed.
- Android manifest and strings XML: 2/2 parsed successfully.
- JavaScript Cast receiver: `node --check` passed.
- Windows batch, PowerShell release script and new Cast PowerShell preflight: ASCII encoding checks passed.
- Focused carried-forward regression set: 18/18 scripts passed (phone preflight, Cast integration, Minimal Dark UI, feature preservation, Live/VOD, background/Android Auto, previous Lint and compiler guards, build-gate, Gradle config, security, continuity, external-media, Windows encoding and native structure).
- A broader 127-script sweep was attempted. The first 40 scripts passed before the overall 5-minute execution window expired; the remaining scripts were not run, so the full suite is not counted as a complete pass.

## Cast implementation checks

- Player top-right Cast button exists in shared native chrome and is attached from both phone player activities.
- Custom receiver credentials use the Cast LOAD credentials/credentialsType fields and are not put in the media title or metadata.
- Receiver confirmation waits for the new per-load ID to reach PLAYING; bounded 30-second startup timeout.
- The phone's provider request is stopped before the TV authenticates. On failed handoff, local playback restoration is attempted.
- Xtream custom receiver path builds provider Live/Movie/Series URLs on the TV.
- M3U mode applies only the limited allowed headers to same-origin requests and rejects browser-restricted headers.
- Stalker mode transfers the phone-resolved URL only; no independent MAG login is claimed.
- The default Cast receiver fallback is restricted to public/header-free M3U URLs that pass credential-safety checks.

## External setup required

The custom receiver App ID is intentionally blank until Google Cast SDK Developer Console registration. The receiver must be hosted at a stable HTTPS address and the app ID configured in `strings.xml`. Without this, Google Default Media Receiver is used; only compatible public M3U URLs can cast. No Google Developer Console account, Cast Application ID, hosting account or physical Cast device was available to configure/test in the authoring environment.

## Not verified

- Android Gradle `:app:compileDebugKotlin`.
- `:app:testDebugUnitTest`.
- Official Android `:app:lintDebug`.
- `:app:assembleDebug`.
- PowerShell execution of all 12 Windows stages.
- Google Cast device discovery/session start on real hardware.
- Public M3U direct playback, custom Xtream receiver authentication, M3U CORS/header compatibility.
- Provider-specific Stalker, Xtream or M3U casting, TV playback continuity after phone disconnect, receiver recovery and sender restoration.
- Physical-device resource/battery testing.

The environment used to prepare the source does not contain the Android SDK or Windows PowerShell. Static contracts and Kotlin syntax parsing do not substitute for Android type compilation, official Lint or real Cast hardware testing.

## Release decision

R4.14 is a source candidate, not a verified APK. Extract into a clean folder and run `BUILD-IPTV-PLAYER-WINDOWS.bat`. Install only if all 12 stages report `BUILD SUCCESSFUL`. Then complete custom receiver registration/hosting and device/provider casting tests before treating Cast as release-ready.

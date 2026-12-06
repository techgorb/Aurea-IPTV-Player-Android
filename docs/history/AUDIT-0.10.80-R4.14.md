# AUREA 0.10.80 — R4.14 source audit

## Change summary

- Google Cast sender framework and AndroidX MediaRouter dependency added.
- `MediaRouteButton` added to the top-right of the shared native phone-player toolbar.
- Sender session lifecycle, remote load, status confirmation, transport controls and fallback handling added.
- Custom Web Receiver code added under `cast-receiver/`.
- Provider handoff payloads support Xtream independent receiver URL construction, supported M3U requests, and Stalker phone-resolved URL fallback.
- Windows Stage 7 and CI include the Cast regression checks.

## Key correctness/safety properties

- No provider credentials are written to Cast media metadata, contentId, title, localStorage or receiver console logs.
- Custom provider credentials travel only in Cast LOAD credentials fields to the selected AUREA custom receiver.
- Xtream stream URLs are resolved on the receiver and hidden from status updates via the Web Receiver URL resolver.
- Direct Default Receiver mode is restricted to M3U URLs without credentials, auth headers, unsupported headers or credential-like URL paths/query names.
- Provider credential payloads are capped at 16 KiB on both sender and receiver. Xtream credentials and stream identifiers have individual size limits.
- M3U headers have an allowlist and are applied only to the original stream origin; browser-restricted headers are rejected.
- Phone playback is stopped before the TV provider request to help one-session providers; phone resources are released only after remote PLAYING confirmation.
- Receiver startup failure/timeout returns failure to sender so it can attempt local restoration.
- No Lint suppression, baseline, `abortOnError=false` or disabled Gradle gate was added.

## Known capability limits

- Xtream independent TV authentication requires user-supplied Custom Receiver App ID and HTTPS receiver hosting.
- Stalker/MAG independent TV-side handshake, MAC authentication and session renewal are not implemented; the current receiver uses the phone-resolved playback URL only.
- M3U with browser-forbidden headers or restrictive CORS may fail.
- DRM/device-binding, provider IP/connection restrictions and unsupported codecs can prevent playback.
- Offline-only content is not castable by this revision.

## Release/build integrity

The existing mandatory `compileDebugKotlin`, unit tests, official Android Lint and APK assembly gates remain. R4.13.2 compiler corrections are carried forward. Focused source-level tests, receiver JavaScript syntax and Kotlin PSI parsing passed; The complete 127-script sweep did not finish within the execution limit. Android Gradle type compilation, official Lint, APK assembly, PowerShell execution, Cast hardware and device testing are not verified here.

Version identity remains `0.10.80` / versionCode `175` because the R4.13.x candidates have not generated a verified APK.

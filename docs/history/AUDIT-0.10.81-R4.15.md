# R4.15 source audit

- Release identity: 0.10.81 / versionCode 176.
- Baseline: R4.14 Google Cast source, based on R4.13.2.
- Xtream playback and downloads now share the media-location refresh contract.
- VOD Cast sends provider credentials only in Cast LOAD credentials to the
  registered AUREA Custom Web Receiver; it does not place them in metadata or
  diagnostics.
- Downloaded local Cast uses an app-private local-file read through a
  token-protected LAN HTTP bridge. Android private URIs are never sent to the TV.
- No project-wide Lint bypass, Lint baseline or `abortOnError=false` was added.
- The Windows 12-stage release gate and mandatory compile/unit-test/Lint/APK
  assembly checks remain enabled.
- This is an unbuilt source candidate. See VALIDATION-0.10.81-R4.15.md.

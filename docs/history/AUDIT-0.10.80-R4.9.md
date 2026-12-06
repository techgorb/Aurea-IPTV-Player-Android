# AUREA IPTV Player 0.10.80 R4.9 — focused source audit

## Playback ownership and category isolation

The former Live/Movies/Series booleans remain compatibility defaults. Explicit category overrides are stored per source ID + media kind + provider category ID. The exact policy is checked when choosing background-capable Media3, when the Activity leaves the foreground, during decoder recovery, immediately before service startup, during service refresh, and when deciding whether a session may continue to another episode. Category changes do not tear down a visible player or unrelated category.

## Android Auto integration boundary

The background owner is a Media3 `MediaLibraryService`. Its browse tree contains only enabled Live TV sources/categories/channels. Channel URL resolution reuses the app's provider clients and strips credentials from displayed metadata. Live next/previous is mapped to the adjacent indexed channel within the same category. Time seeking is removed for Live; seekable VOD gets 10-second seek-forward/back commands. The `onStartCommand` override calls the `MediaSessionService` superclass to preserve the documented media-button and crash-recovery behaviour.

Android Auto is an audio browsing/playback interface, not the in-car VOD video UI. Support still needs a real phone/head-unit test.

## Auto-next correctness

One resolver and one-shot transition guard are shared by VLC, foreground Media3 and background Media3. Provider ordering must be complete and match the current playing episode before the resolver crosses seasons. Stalker fetches each season sequentially and stops after a failed/incomplete season. Xtream uses full series episode results. M3U only permits cross-season resolution when a verified companion API provides the complete sequence; plain M3U remains limited to a consecutive cached episode in the same season.

## Remaining risks / environment boundary

Static source checks, PSI syntax parsing and XML parsing do not prove the Android build compiles. Media3 session API type signatures, Android Auto head-unit behaviour, vendor background restrictions and provider-specific playback must be tested by the Windows Gradle release gate and on target devices. No APK or successful Gradle build is claimed by this audit.

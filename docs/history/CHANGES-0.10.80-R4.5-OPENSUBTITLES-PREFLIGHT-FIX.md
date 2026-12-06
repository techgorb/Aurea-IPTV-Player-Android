# AUREA IPTV Player 0.10.80 R4.5 — OpenSubtitles stage [9/12] correction

Application identity remains `0.10.80` / versionCode `171`. R4.5 is a source-package revision; it does not change the installed app version.

## Changes

- Added a native, themed OpenSubtitles API-key editor directly inside the shared player action sheet for both Media3 and LibVLC playback.
- The API-key field uses compact IME flags (`IME_FLAG_NO_EXTRACT_UI`, `IME_FLAG_NO_FULLSCREEN`) and `IME_ACTION_DONE` saves the key. The editor requests the keyboard when opened.
- The shared player sheet uses WindowInsetsCompat IME insets and resizes/moves above the keyboard. Both player Activities use `adjustResize`.
- Saving and enabling the API key runs inside `withContext(Dispatchers.IO)`. The shared client path encrypts the key with the Android Keystore-backed credential vault, commits it synchronously, enables the provider only after a successful write, decrypts it for read-back verification, and checks the enabled state.
- Opening subtitle search checks enabled/key state on `Dispatchers.IO` in both playback paths.
- The OpenSubtitles search button is attached exactly once to its owning panel in each backend. Keyboard Search/Done invokes the same button action.
- Stage [9/12] PowerShell preflight now checks the actual scoped API-key editor blocks, Done-to-save action, keyboard request, IME inset path, IO-scoped secure save/read-back contract, manifest resize mode, and exactly-one search-button attachment in both backends.
- Updated a stale historical subtitle-settings regression to validate the current player-side editor rather than the retired Settings redirect.

## Preserved

- OpenSubtitles account credentials remain optional and encrypted; short-lived bearer tokens remain memory-only.
- Existing OpenSubtitles request host restrictions, registered User-Agent, search/download flow, subtitle import and overlay playback are unchanged.
- Settings still exposes provider enablement, API-key save/remove and optional account controls.
- Application version, dependencies, playback engines, source management, scanning, catalogue, downloads and player feature set are unchanged.

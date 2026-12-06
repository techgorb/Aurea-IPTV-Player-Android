# Deep source audit — AUREA IPTV Player 0.10.80 R4.6

## Exact compile-error audit

The two source locations reported by the user call:

`IptvPlaybackFactory.mediaItem(player, freshUrl, state.source.server, state.mimeType, state.cacheKey)`

R4.6 adds `var cacheKey: String` to the private `State` declaration and passes it into the `State` constructor from `attach()`. Both calls now resolve to the same property. No unresolved use of `state.cacheKey` remains without a matching declaration.

## Ownership propagation audit

Every `PlaybackRecoveryManager.attach()` call is checked:

- Activity reattachment of an existing runtime player passes `retained.cacheKey`.
- Initial Media3 foreground player passes `activeOfflineCacheKey`.
- Foreground alternate-decoder replacement passes `activeOfflineCacheKey`.
- Background service replacement passes `active.cacheKey`.

The `attach()` default keeps any older optional call site source-compatible, while production ownership paths explicitly pass the retained key. Reattachment updates a key only when nonblank.

## Cache semantics

`cacheKey` and `offlineCacheId` are separate identities and remain separate:

- `cacheKey` is a Media3 custom `MediaItem` key. It must be retained when refreshing a provider URL so the refreshed MediaItem still maps to the original progressive/offline or online cache entry.
- `offlineCacheId` is the namespace for encrypted cache-only playback. It is still passed to `IptvPlaybackFactory.create()` to configure the cache-only source.
- URI-keyed HLS/DASH cache records have a cache ID but no progressive custom key. R4.6 does not synthesize or force a custom key for them.

## Build and Lint safeguards

The stage [7/12] PowerShell preflight now verifies the state property, attach argument/default, constructor forwarding, refresh access, and foreground/background call-site forwarding. The new Python regression mirrors these source contracts and runs in CI. Historical AndroidX Media3 `OptIn`, ByteOrderMark, Back-navigation, manifest, TextView import and prior compiler guards remain present.

## Verification boundary

All targeted source contracts listed in `VALIDATION-0.10.80-R4.6.md` passed. Android Gradle compilation/Lint/APK assembly and native Windows execution remain unverified until the package is run with the user's installed Android SDK and PowerShell.

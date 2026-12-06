# AUREA IPTV Player 0.10.80 R4.6 — PlaybackRecoveryManager cache-key compile fix

## User-reported build failure

The user's actual Windows Gradle output failed at `:app:compileDebugKotlin` with:

- `PlaybackRecoveryManager.kt:446:86 Unresolved reference 'cacheKey'`
- `PlaybackRecoveryManager.kt:535:82 Unresolved reference 'cacheKey'`

The NDK `ndk.dir is not set` messages were not the build failure: the configured SDK NDK 27.0.12077973 was found and its `llvm-strip` process started successfully. The failing task was Kotlin compilation.

## Root cause

The two recovery branches rebuild a Media3 `MediaItem` after a provider URL refresh and correctly attempted to reuse the original `state.cacheKey`. However, `PlaybackRecoveryManager.State` did not declare or receive that value. The `attach()` API also did not accept the key, even though the process-wide `PlayerBackgroundRuntime.Snapshot` already retained it.

## Fix

- Added a mutable `cacheKey: String` property to `PlaybackRecoveryManager.State`.
- Added a backward-compatible `cacheKey: String = ""` argument to `PlaybackRecoveryManager.attach()`.
- Passed the key into newly-created recovery state.
- When an already-attached player is attached again, refresh the stored key only when the new key is nonblank. This avoids overwriting a known key with an omitted default during lifecycle reattachment.
- Threaded the exact key through every owner path:
  - retained foreground player from `PlayerBackgroundRuntime.Snapshot`;
  - normal foreground Media3 player (`activeOfflineCacheKey`);
  - foreground alternate-decoder replacement;
  - background-service alternate-decoder replacement (`active.cacheKey`).
- Both provider URL-refresh branches now resolve `state.cacheKey` to a declared state property.
- Kept the `cacheKey` / `cacheId` distinction intact. `cacheKey` is the Media3 `MediaItem` custom key used for progressive downloads and online stream cache identity. `offlineCacheId` remains the separate encrypted cache namespace used for cache-only playback. URI-keyed HLS/DASH records continue without a progressive custom key.
- Added `tests/check-0.10.80-playback-recovery-cache-key.py` and included it in CI.
- Extended the Windows stage [7/12] preflight to check the state property, attach argument, constructor propagation, provider-refresh use, and all Activity/service handoff call sites.

## Application identity

- `versionName`: `0.10.80`
- `versionCode`: `171`
- Source archive revision: `R4.6`
- No new dependency, database migration, manifest permission, or app-version bump.

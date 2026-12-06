# AUREA IPTV Player 0.10.80 R4.4 — deep source audit

## Why the reported preflight failed

The R4.3 Windows stage [7/12] used one compound Boolean condition to validate multiple independent VLC-first and Media3-recovery invariants. It emitted only one generic message, so the user's console output did not identify the exact failing clause. R4.4 replaces it with per-invariant failures and adds a Python test that evaluates the same regular-expression patterns against each relevant Kotlin source.

## Substantive defects found and fixed

### Decoder retry ordering

A Media3 codec error classified as an unsupported setting could request a LibVLC compatibility fallback before Media3 tried another decoder. R4.4 moves the alternate Media3 decoder attempt ahead of compatibility fallback. The `0x80001019` path selects software-first; normal hardware-first/auto recovery still retains the complete codec candidate list.

### Background service retry ownership

Previously, the recovery manager could set a one-shot alternate-decoder request while the app's foreground Activity was no longer available to consume it. The background service only updated its notification and retained the failed Media3 player. The Activity removes its own playback listener during `onStop`, so the service is the active recovery consumer for a retained background session. R4.4 adds service-side consumption and an owner-checked Media3 player rebuild. The replacement uses the retained item/URL, position, speed, track-selection parameters, MIME hint, progressive cache key, offline flag and encrypted CACHE ID, and is attached to a replacement MediaSession. The previous service listener is detached before the runtime owner releases the failed player.

The retry is delayed briefly to give a still-alive Activity its normal path first. Before replacing the player, the service checks that the failed player is still the current process-wide runtime owner and that background playback remains enabled. If the Activity already cleared/replaced that owner, the service does nothing.

### Encrypted CACHE-only boundary

`offlineCacheId` remains independent from a progressive `DataSpec` custom cache key. URI-keyed adaptive downloads do not acquire a progressive custom key. A decoder retry constructs the same cache-only `CacheDataSource` with the same namespace and no provider upstream. If all Media3 decoder orders fail, the app reports the offline decode failure rather than switching engines or making network requests.

### Live TV recovery state

When a Live TV alternate URL is selected, the retained runtime URL is updated. Any decoder retry already scheduled for the failed transport is cancelled, and temporary one-shot decoder preferences are removed. This prevents a successful transport fallback from leaving a stale software-first override for a later channel/title.

### Foreground-service preference boundary

Notification/session refresh now checks the background preference for the active content kind. Foreground-only codec retries cannot inadvertently start the playback foreground service.

### Dead recovery branch

An old `unsupportedDecodeFormat` branch was unreachable because that condition was already handled by the combined codec/format recovery branch above it. The duplicate branch was removed so all decode-format failures follow one explicit decoder-first policy.

## Preflight consistency

Stage [7/12] now checks, separately:
- Media3 requests and the Activity's LibVLC fallback consumer.
- Primary VLC failure return to Media3.
- Alternate Media3 decoder ordering and `0x80001019` handling.
- Encrypted CACHE ID retention and file-vs-cache routing.
- Background service retry consumption, replacement player ownership, cache identity and MediaSession reattachment.
- Service refresh suppression when background playback is disabled.
- Live alternate-format cancellation of the pending decoder override and retained URL update.
- Neutral transition wording, shared UI, subtitle actions and bottom-row aspect control.

All these exact .NET-style regexes are mirrored and passed in Python. Windows PowerShell itself was not available here, so the live PowerShell command remains unexecuted.

## Release assessment

Source-level regressions, historical protection checks, Android XML parsing, source encoding checks and build-gate completeness pass. Actual Gradle compilation, Android Lint, APK assembly and device tests remain outstanding because this environment lacks PowerShell/Android SDK and could not download the Gradle distribution. See `VALIDATION-0.10.80-R4.4.md`.

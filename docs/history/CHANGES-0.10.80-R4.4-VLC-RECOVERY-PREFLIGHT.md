# AUREA IPTV Player 0.10.80 — R4.4 VLC recovery and preflight correction

R4.4 is a source-package revision of application versionName `0.10.80`, versionCode `171`. It does not change the application release identity, Gradle dependencies, database schema, source-provider protocols or download implementation.

## Deep correction for the reported [7/12] failure

The previous Windows check reported the VLC-first/Media3 recovery policy as one compound failure. R4.4 replaces that opaque message with individual diagnostics for primary LibVLC routing, Media3 retry requests, decoder ordering, background-session protection, encrypted CACHE identity, neutral transition status and service-owned recovery. The stage-7 regexes are also mirrored in a Python contract so their exact patterns are tested against the actual Kotlin source.

The deeper code review found and corrected these recovery cases:

1. **Known Media3 unsupported-setting codec failure (`0x80001019`):** it no longer jumps directly to VLC before trying another Media3 decoder. Auto/known-unsupported-setting goes software-first; Hardware tries the alternate software order after hardware; Software follows the selected software policy. Codec candidates remain available to Media3 rather than being filtered out.
2. **Background playback after the player Activity is destroyed:** the foreground playback service now consumes a pending Media3 decoder-retry request and can rebuild the same Media3 session itself. It preserves the current item, retained playback URL, position, speed, track-selection parameters, offline/cache identity and MediaSession owner. It never launches the foreground-only VLC Activity for a background-owned session. When the alternate decoder is exhausted, the session remains Media3-owned and reports the failure rather than changing engines.
3. **Encrypted adaptive CACHE downloads:** alternate Media3 decoder attempts retain the original cache namespace and cache-only data source. A cache miss cannot silently reach the provider. Once Media3 decoder modes are exhausted, the app stops with a cache-specific error; it never bypasses the encrypted CACHE record by switching to VLC.
4. **Foreground-only sessions:** a diagnostics/notification refresh now checks the content-type background preference before starting the playback foreground service. A foreground decoder retry cannot create a background service when the user has not enabled it.
5. **Live transport alternatives:** when an alternate Live TV format is selected, the pending decoder override is cancelled and the selected URL is written back to the retained runtime snapshot. A later background retry therefore uses the current transport and does not inherit a stale software-first preference.
6. **Recovery routing cleanup:** an unreachable duplicate unsupported-decode-format branch was removed. Unsupported decode formats use the same alternate-decoder-first sequence before any foreground compatibility handoff.

## Preserved playback policy

- LibVLC 3.7.7 remains the first choice for eligible ordinary foreground streams and regular offline files.
- Media3 remains the automatic path when primary LibVLC cannot open/start/play the item.
- Media3 decoder recovery is attempted before a compatibility engine handoff for decoder/format failures.
- Background-enabled and encrypted adaptive CACHE-only sessions stay on Media3.
- Hardware remains the default decoder preference; Software and Auto remain selectable.
- Existing 1,200 ms Live / 3,000 ms VOD VLC cache policy, owner-safe service teardown and shared player chrome are retained.

## Preflight and regression changes

- Stage [7/12] no longer hides all VLC-first failures behind one compound message; each failure identifies the missing invariant.
- The PowerShell preflight now checks the background service's pending-decoder consumption, replacement-player construction, offline cache/file routing, runtime owner update, MediaSession reattachment and scope teardown.
- The PowerShell gate checks the Live TV decoder-override cancellation and retained-URL update.
- `tests/check-0.10.80-vlc-first-policy.py` and `tests/check-0.10.80-phone-preflight-contract.py` now test the added service and Live TV recovery paths. The phone preflight contract also evaluates the same .NET-style regex patterns used by stage [7/12] against the Kotlin sources.
- Historical regression expectations that encoded the old direct-to-VLC decoder behavior were changed to enforce the new alternate-Media3-decoder-first behavior.
- Existing Lint/compiler protections, 12-stage Windows batch, mandatory Android Lint stage, failed-build APK cleanup and release identity checks remain.

## User-facing copy

No internal recovery explanation or conversation-derived style phrase is exposed as app copy. Backend changes remain hidden. Status labels remain neutral.

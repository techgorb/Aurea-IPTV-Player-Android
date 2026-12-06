#!/usr/bin/env python3
"""Deep source contract for VLC-first routing, Media3 fallback, background and encrypted cache protection."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"
def read(path: str) -> str:
    return (SRC / path).read_text(encoding="utf-8")

mobile = read("ui/MobilePlayerActivity.kt")
recovery = read("ui/PlaybackRecoveryManager.kt")
vlc = read("ui/VlcFallbackActivity.kt")
runtime = read("ui/PlayerBackgroundRuntime.kt")
offline = read("data/OfflineContentStore.kt")
background = read("data/BackgroundPlaybackPreferences.kt")
factory = read("provider/IptvPlaybackFactory.kt")
service = read("ui/PlaybackKeepAliveService.kt")
workflow = (ROOT / ".github/workflows/android-phone-build.yml").read_text(encoding="utf-8")
preflight = (ROOT / "scripts/check-phone-regressions.ps1").read_text(encoding="ascii")

checks = {
    "ordinary foreground streams choose LibVLC before constructing Media3": (
        mobile.index("if (!forceMedia3ForCurrentItem && !encryptedCacheOnly && !backgroundAllowed && vlcCanOpen)")
        < mobile.index("IptvPlaybackFactory.create(")
    ),
    "primary LibVLC eligibility is bounded to supported schemes": all(
        token in mobile for token in ("http", "https", "rtsp", "rtsps", "file", "content", "vlcCanOpen")
    ),
    "background-enabled and encrypted cache-only entries skip primary LibVLC": (
        "!encryptedCacheOnly && !backgroundAllowed && vlcCanOpen" in mobile
    ),
    "primary VLC failure sets one-shot Media3 retry before restarting the same item": (
        "RESULT_RETRY_WITH_MEDIA3 -> {" in mobile
        and "forceMedia3ForCurrentItem = true" in mobile
        and "pendingPrimaryFallbackPositionMs" in mobile
        and "startPlayback()" in mobile
    ),
    "the Media3 retry flag suppresses a second immediate primary VLC launch": (
        "if (!forceMedia3ForCurrentItem && !encryptedCacheOnly && !backgroundAllowed && vlcCanOpen)" in mobile
    ),
    "VLC startup timeout and media errors return to Media3 only for primary attempts": (
        "if (isPrimaryAttempt && !primaryPlaybackStarted" in vlc
        and 'returnToMedia3("startup_timeout")' in vlc
        and "if (isPrimaryAttempt)" in vlc
        and 'returnToMedia3("libvlc_media_error")' in vlc
    ),
    "Media3 codec and parser recovery remains active": all(
        token in recovery for token in ("ERROR_CODE_DECODING_FAILED", "DecoderInitializationException", "unsupportedContainer", "unsupportedDecodeFormat")
    ),
    "Media3 attempts the alternate decoder before final VLC compatibility fallback": (
        '"hardware_first" -> "software_first"' in recovery
        and "state.softwareFallbackRequested = true" in recovery
        and "decoderModesExhausted=true nextEngine=libvlc" in recovery
    ),
    "background playback preference is consulted at recovery time for exact source and category": (
        "BackgroundPlaybackPreferences.enabled(state.context, state.source.id, state.item.kind, state.item.categoryId)" in recovery
        and "import com.techgorb.iptv.nativeapp.data.BackgroundPlaybackPreferences" in recovery
    ),
    "background-enabled Media3 sessions block VLC fallback for unsupported containers": (
        'blockVlcFallbackForBackground(state, error, "unsupported_container")' in recovery
    ),
    "background-enabled Media3 sessions block compatibility handoff after alternate decoder exhaustion": (
        'blockVlcFallbackForBackground(state, error,' in recovery
        and 'if (unsupportedSetting) "unsupported_setting_fast_path" else "media3_decoder_modes_exhausted"' in recovery
    ),
    "unsupported-setting fast path is a decoder-recovery reason, not an early VLC transition": (
        'reason=${if (unsupportedSetting) "unsupported_setting_fast_path" else "decoder_recovery"}' in recovery
        and recovery.index('if (nextMode != null && !state.softwareFallbackRequested)') < recovery.index('if (blockVlcFallbackForBackground(state, error,', recovery.index('if (nextMode != null && !state.softwareFallbackRequested)'))
    ),
    "blocking fallback retains Media3 and refreshes its existing service rather than stopping it": (
        '"VLC_FALLBACK_BLOCKED_BACKGROUND"' in recovery
        and "state.uiMessage = \"Playback couldn't continue.\"" in recovery
        and "PlaybackKeepAliveService.refresh(state.context)" in recovery
        and "PlaybackKeepAliveService.stop(state.context)" not in recovery
    ),
    "background service consumes decoder retry when the Activity is no longer alive": (
        "override fun onPlayerError(error: PlaybackException)" in service
        and "PlaybackRecoveryManager.takeSoftwareFallbackRequest(failed)" in service
        and "decoder_mode_pending_${active.source.id}" in service
        and "retryBackgroundMedia3Decoder(failed)" in service
    ),
    "Activity detaches its foreground listeners before the background service owns the retained player": (
        "override fun onStop()" in mobile
        and "playbackUiListener?.let(active::removeListener)" in mobile
        and "PlayerBackgroundRuntime.keep(active!!, source!!, item!!" in mobile
        and "player.addListener(listener)" in service
        and "observedPlayer = player" in service
    ),
    "background retry rebuilds the same Media3 item with speed, tracks, URL and cache namespace": all(
        token in service for token in (
            "failed.playbackParameters.speed", "failed.trackSelectionParameters", "active.resolvedUrl",
            "active.offlineCacheId.takeIf { it.isNotBlank() }",
            "offlineFilePlayback = active.offline && active.offlineCacheId.isBlank()",
            "IptvPlaybackFactory.mediaItem(", "PlayerBackgroundRuntime.keep(", "attachSession(replacement)"
        )
    ),
    "background retry is restricted to the currently owned service session and preference": all(
        token in service for token in (
            "snapshot()?.takeIf { it.player === failed }",
            "BackgroundPlaybackPreferences.enabled(this, initial.source.id, initial.kind, initial.item.categoryId)",
            "BackgroundPlaybackPreferences.enabled(this@PlaybackKeepAliveService, active.source.id, active.kind, active.item.categoryId)",
            "if (observedPlayer === failed)", "recoveryScope.cancel()"
        )
    ),
    "foreground-only playback cannot start the background foreground-service": (
        "val active = PlayerBackgroundRuntime.snapshot()?.takeIf { it.player === player } ?: return" in service
        and "context, active.source.id, active.kind, active.item.categoryId" in service
        and "fun start(context: Context, player: Player)" in service
    ),
    "all VLC fallback requests are centralized behind the background guard": (
        recovery.count("state.vlcFallbackRequested = true") == 2
        and recovery.count("blockVlcFallbackForBackground(state, error") == 2
    ),
    "encrypted cache-only playback may retry Media3 decoders but never switches away from its cache": (
        "val cacheBackedOffline = state.offline && state.cacheBackedOffline" in recovery
        and "if (cacheBackedOffline && unsupportedContainer)" in recovery
        and "if (codecFailure || unsupportedDecodeFormat)" in recovery
        and recovery.index("if (codecFailure || unsupportedDecodeFormat)") < recovery.index("if (cacheBackedOffline) {", recovery.index("if (codecFailure || unsupportedDecodeFormat)"))
        and "reason=cache_only_decoder_modes_exhausted" in recovery
        and "OFFLINE_CODEC_FALLBACK_BLOCKED" in recovery
    ),
    "background-enabled Media3 sessions attempt an alternate decoder before blocking engine handoff": (
        recovery.index("if (codecFailure || unsupportedDecodeFormat)") < recovery.index("if (blockVlcFallbackForBackground(state, error,", recovery.index("if (codecFailure || unsupportedDecodeFormat)"))
        and 'BackgroundPlaybackPreferences.enabled(state.context, state.source.id, state.item.kind, state.item.categoryId)' in recovery
        and "state.uiMessage = \"Playback couldn\'t continue.\"" in recovery
    ),
    "known unsupported-setting codec errors choose software-first instead of skipping Media3 recovery": (
        '"default" -> if (unsupportedSetting) "software_first" else "hardware_first"' in recovery
        and 'reason=${if (unsupportedSetting) "unsupported_setting_fast_path" else "decoder_recovery"}' in recovery
        and "state.softwareFallbackRequested = true" in recovery
    ),
    "successful Live TV transport retry cancels stale decoder override": (
        "cancelDecoderRetryForAlternateLiveFormat(active)" in mobile
        and "fun cancelDecoderRetryForAlternateLiveFormat(player: ExoPlayer?)" in recovery
        and "DECODER_ALTERNATE_FALLBACK_CANCELLED" in recovery
        and 'val pendingKey = "decoder_mode_pending_${state.source.id}"' in recovery
        and '.remove(pendingKey)' in recovery
        and 'remove("software_decoder_fallback_pending_${state.source.id}")' in recovery
    ),
    "background retry retains the latest selected Live TV transport URL": (
        "resolvedPlaybackUrl = liveCandidates[liveCandidateIndex]" in mobile
        and "PlayerBackgroundRuntime.updateResolvedUrl(active, resolvedPlaybackUrl)" in mobile
        and "PlaylistUrls.parse(url).url" in service
    ),
    "all CACHE records retain their cache-only namespace separately from a progressive custom key": (
        'activeOfflineCacheId = offlineRecord\n                    ?.takeIf { it.storageKind == "CACHE" }?.cacheId.orEmpty()' in mobile
        and "activeOfflineCacheKey" in mobile
        and "offlineCacheId = activeOfflineCacheId.takeIf" in mobile
    ),
    "URI-keyed adaptive cache records do not receive a progressive custom cache key": (
        'offlineRecord?.storageKind == "CACHE" && offlineRecord.cacheKeyMode == "custom" -> offlineRecord.cacheId' in mobile
        and 'if (customCacheKey.isNotBlank()) setCustomCacheKey(customCacheKey)' in factory
        and 'cacheKeyMode: String = "uri"' in offline
    ),
    "cache-only namespace survives Activity/background-session retention": (
        "val offlineCacheId: String" in runtime
        and 'offlineCacheId: String = ""' in runtime
        and "retained.offlineCacheId" in mobile
        and "PlayerBackgroundRuntime.keep(active, source, item, url, activeMimeType, activeOfflineCacheKey, isOfflinePlayback, activeOfflineCacheId)" in mobile
    ),
    "alternate Media3 decoder rebuild reuses the cache-only namespace and file/cache distinction": (
        "offlineCacheId = activeOfflineCacheId.takeIf { it.isNotBlank() }" in mobile
        and "offlineFilePlayback = isOfflinePlayback && activeOfflineCacheId.isBlank()" in mobile
        and "cacheBackedOffline = activeOfflineCacheId.isNotBlank()" in mobile
    ),
    "Windows preflight no longer requires backend-specific connection text": (
        "$vlcActivity -notmatch 'text = \"Connecting'" in preflight
        and "Connecting to stream" in preflight
    ),
    "the deep VLC-first policy test runs in CI": "tests/check-0.10.80-vlc-first-policy.py" in workflow,
}

failed = [name for name, ok in checks.items() if not ok]
for name, ok in checks.items():
    print(("PASS" if ok else "FAIL") + ": " + name)
if failed:
    raise SystemExit("VLC-first policy contract failed: " + "; ".join(failed))
print(f"PASS: {len(checks)}/{len(checks)} VLC-first policy contracts")

#!/usr/bin/env python3
"""Contract checks for AUREA's automatic, user-transparent playback recovery."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"

def read(relative: str) -> str:
    return (SRC / relative).read_text(encoding="utf-8")

gradle = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
workflow = (ROOT / ".github/workflows/android-phone-build.yml").read_text(encoding="utf-8")
manifest = (ROOT / "app/src/main/AndroidManifest.xml").read_text(encoding="utf-8")
mobile = read("ui/MobilePlayerActivity.kt")
settings = read("ui/MobileSettingsActivity.kt")
vlc = read("ui/VlcFallbackActivity.kt")
recovery = read("ui/PlaybackRecoveryManager.kt")
factory = read("provider/IptvPlaybackFactory.kt")
phone_preflight = (ROOT / "scripts/check-phone-regressions.ps1").read_text(encoding="ascii")
all_app_sources = "\n".join(p.read_text(encoding="utf-8") for p in (SRC).rglob("*.kt"))

checks = {
    "release identity is 0.10.86 / code 181": 'versionName = "0.10.86"' in gradle and "versionCode = 181" in gradle,
    "LibVLC 3.7.7 remains packaged as an internal compatibility engine": 'implementation("org.videolan.android:libvlc-all:3.7.7")' in gradle,
    "LibVLC is launched first for supported online streams and offline files": "launchPrimaryVlc(" in mobile and "primaryAttempt = true" in mobile and "!encryptedCacheOnly" in mobile,
    "Media3 remains available as an automatic fallback": "forceMedia3ForCurrentItem" in mobile and "RESULT_RETRY_WITH_MEDIA3" in mobile and "IptvPlaybackFactory.create(" in mobile,
    "background-enabled sessions stay on Media3 during compatibility recovery": "!backgroundAllowed" in mobile and "blockVlcFallbackForBackground(state, error" in recovery and "BackgroundPlaybackPreferences.enabled(state.context, state.source.id, state.item.kind, state.item.categoryId)" in recovery and "VLC_FALLBACK_BLOCKED_BACKGROUND" in recovery,
    "encrypted cache-only sessions stay cache-only in all cache-key modes": "activeOfflineCacheId" in mobile and "cacheBackedOffline = activeOfflineCacheId.isNotBlank()" in mobile and "offlineCacheId = activeOfflineCacheId.takeIf" in mobile and "OFFLINE_CODEC_FALLBACK_BLOCKED" in recovery,
    "LibVLC startup timeout and media errors return automatically to Media3": "primaryStartupTimeout" in vlc and 'returnToMedia3("startup_timeout")' in vlc and 'returnToMedia3("libvlc_media_error")' in vlc,
    "LibVLC Activity is internal-only": bool(re.search(r'<activity[^>]*android:name="\.ui\.VlcFallbackActivity"[^>]*android:exported="false"', manifest)),
    "no player-engine preference or user selector remains": "PlaybackEnginePreferences" not in all_app_sources and "PreferredPlaybackEngine" not in all_app_sources and "Change preferred player" not in settings and "PREFERRED PHONE PLAYER" not in settings,
    "Settings expose decoder preference without revealing internal playback backends": "VIDEO DECODER" in settings and "Hardware · default" in settings and "LibVLC" not in settings and "Media3" not in settings and "Change preferred player" not in settings,
    "decoder preferences expose Hardware default, Software and Auto": all(x in settings for x in ("Hardware · default", "PlayerDecoderPreference.SOFTWARE", "PlayerDecoderPreference.AUTO")),
    "unsupported containers request compatibility fallback while unsupported decode formats try Media3 decoder recovery first": (
        "if (unsupportedContainer)" in recovery
        and "if (codecFailure || unsupportedDecodeFormat)" in recovery
        and "state.vlcFallbackRequested = true" in recovery
        and recovery.index("if (codecFailure || unsupportedDecodeFormat)") < recovery.index("state.vlcFallbackRequested = true", recovery.index("if (codecFailure || unsupportedDecodeFormat)"))
    ),
    "decoder initialization and codec failures are detected": "ERROR_CODE_DECODING_FAILED" in recovery and "DecoderInitializationException" in recovery,
    "known unsupported hardware setting retries software-first inside Media3": (
        "classification=unsupported_setting" in recovery
        and "unsupported_setting_fast_path" in recovery
        and '"default" -> if (unsupportedSetting) "software_first" else "hardware_first"' in recovery
        and recovery.index("if (nextMode != null && !state.softwareFallbackRequested)") < recovery.index("if (blockVlcFallbackForBackground(state, error,", recovery.index("if (nextMode != null && !state.softwareFallbackRequested)"))
    ),
    "alternate decoder attempt occurs before final compatibility fallback": '"hardware_first" -> "software_first"' in recovery and "state.softwareFallbackRequested = true" in recovery and "decoderModesExhausted=true nextEngine=libvlc" in recovery,
    "Media3 error recovery can still launch the internal LibVLC compatibility route": "takeVlcFallbackRequest(active)" in mobile and "launchVlcFallback(active, source, item, kind, error)" in mobile,
    "primary and fallback handoffs preserve title position speed and saved subtitle": all(x in mobile for x in ["EXTRA_POSITION_MS", "EXTRA_PLAYBACK_SPEED", "EXTRA_SUBTITLE_PATH"]),
    "LibVLC primary failure returns a resume position to the Media3 launcher": "EXTRA_RESULT_POSITION_MS" in vlc and "pendingPrimaryFallbackPositionMs" in mobile and "resumePosition" in mobile,
    "LibVLC failure before playback preserves the previous resume point": "lastKnownPositionMs.takeIf { it > 0L }" in vlc and "lastKnownPositionMs = startPositionMs" in vlc,
    "fallback preserves resume and speed in LibVLC": "player.setTime(" in vlc and "player.setRate(speed)" in vlc,
    "LibVLC primary controls retain video, audio, subtitle and speed selection": all(x in vlc for x in ["showVideoTracks", "showAudioTracks", "showSubtitleTracks", "showPlaybackSpeeds", "getVideoTracks()", "getAudioTracks()", "getSpuTracks()"]),
    "VLC gesture surface has touch handlers independent of the rendered video surface": "configureGestureControls(gestureSurface)" in vlc and "GestureDetector" in vlc and "MotionEvent.ACTION_MOVE" in vlc and "MotionEvent.ACTION_UP" in vlc,
    "cross-engine handoff includes video track identity": "EXTRA_RESULT_VIDEO_TRACK_LABEL" in vlc and "pendingVlcVideoTrackLabel" in mobile and "C.TRACK_TYPE_VIDEO" in mobile,
    "saved subtitle is passed to the fallback player": 'downloadedSubtitleOverlay?.isActive == true' in mobile and 'savedSubtitle?.file?.takeIf { it.isFile }?.absolutePath.orEmpty(), error' in mobile and 'EXTRA_SUBTITLE_PATH' in vlc,
    "encrypted cache-only offline playback is never bypassed": "cacheBackedOffline" in recovery and "OFFLINE_CODEC_FALLBACK_BLOCKED" in recovery,
    "alternate live stream formats are tried internally before engine fallback": "EXTRA_ALTERNATE_URLS" in vlc and "tryNextAlternate(player)" in vlc and bool(re.search(r"putStringArrayListExtra\(\s*VlcFallbackActivity\.EXTRA_ALTERNATE_URLS", mobile)),
    "fallback surface does not expose technical engine names": all(x not in vlc for x in ["Media3 failed", "VLC · preferred", "Opening VLC playback engine", "VLC could not open"]),
    "primary and fallback status messages use the same neutral wording": 'text = "Connecting…"' in vlc and 'MediaPlayer.Event.Opening -> setStatus("Connecting…")' in vlc and "Connecting…" in recovery and "Connecting to stream" not in vlc and "This stream couldn't be played." in vlc,
    "fallback uses the shared persisted decoder policy with hardware default": "PlayerDecoderPreference.applyTo(media, this)" in vlc and "getString(KEY, HARDWARE)" in read("provider/PlayerDecoderPreference.kt"),
    "sensitive redirect headers are not passed into LibVLC": all(x not in vlc for x in [':http-referrer=', ':http-origin=', ':http-cookie=', ':http-authorization=']),
    "automatic engine-management test is part of CI": "tests/check-0.10.77-automatic-player-management.py" in workflow,
    "Windows release preflight checks automatic player management": "automatic playback management" in phone_preflight.lower() and "PlaybackEnginePreferences" not in phone_preflight,
}
failed = [name for name, ok in checks.items() if not ok]
for name, ok in checks.items():
    print(("PASS" if ok else "FAIL") + ": " + name)
if failed:
    raise SystemExit("Automatic playback management contract failed: " + "; ".join(failed))
print(f"PASS: {len(checks)}/{len(checks)} automatic playback management contracts")

#!/usr/bin/env python3
"""Source-level contract for LibVLC-first playback and automatic Media3 recovery."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"

def read(path: str) -> str:
    return (SRC / path).read_text(encoding="utf-8")

gradle = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
manifest = (ROOT / "app/src/main/AndroidManifest.xml").read_text(encoding="utf-8")
activity = read("ui/VlcFallbackActivity.kt")
recovery = read("ui/PlaybackRecoveryManager.kt")
mobile = read("ui/MobilePlayerActivity.kt")
factory = read("provider/IptvPlaybackFactory.kt")
diagnostics = read("ui/PlaybackDiagnostics.kt")
workflow = (ROOT / ".github/workflows/android-phone-build.yml").read_text(encoding="utf-8")
phone_preflight = (ROOT / "scripts/check-phone-regressions.ps1").read_text(encoding="ascii")
decoder_pref = read("provider/PlayerDecoderPreference.kt")

checks = {
    "LibVLC 3.7.7 is pinned as a direct dependency": 'implementation("org.videolan.android:libvlc-all:3.7.7")' in gradle,
    "LibVLC is the first-choice player for regular streams": "launchPrimaryVlc(" in mobile and "primaryAttempt = true" in mobile,
    "Media3 is used automatically when the first-choice player fails": "RESULT_RETRY_WITH_MEDIA3" in activity and "forceMedia3ForCurrentItem" in mobile and "IptvPlaybackFactory.create(" in mobile,
    "background-enabled and encrypted-cache playback remains on Media3": "!backgroundAllowed" in mobile and "!encryptedCacheOnly" in mobile and "OFFLINE_CODEC_FALLBACK_BLOCKED" in recovery,
    "VLC startup and playback errors automatically return to Media3": 'returnToMedia3("startup_timeout")' in activity and 'returnToMedia3("libvlc_media_error")' in activity and "RESULT_RETRY_WITH_MEDIA3" in mobile,
    "VLC tries alternate live output URLs before returning to Media3": "tryNextAlternate(player)" in activity and "EXTRA_ALTERNATE_URLS" in mobile,
    "fallback Activity is declared and not externally exported": bool(re.search(r'<activity[^>]*android:name="\.ui\.VlcFallbackActivity"[^>]*android:exported="false"', manifest)),
    "Windows PowerShell preflight matches the non-null LibVLC local constructor": r"MediaPlayer\(vlc\)" in phone_preflight and r"MediaPlayer\(libVlc\)" not in phone_preflight,
    "LibVLC uses a non-null local instance for its constructors": 'val vlc = LibVLC(this, options)' in activity and 'MediaPlayer(vlc)' in activity and 'Media(vlc, Uri.parse(url))' in activity and 'MediaPlayer(libVlc)' not in activity and 'Media(libVlc,' not in activity,
    "LibVLC attaches to SurfaceView for hardware video output": 'attachViews(videoLayout, null, true, false)' in activity,
    "initial and alternate media use the persisted decoder policy": activity.count("PlayerDecoderPreference.applyTo(media, this)") >= 2 and "HARDWARE -> media.setHWDecoderEnabled(true, true)" in decoder_pref,
    "high-resolution playback keeps VLC frame-drop defaults": '--no-drop-late-frames' not in activity and '--no-skip-frames' not in activity,
    "adaptive VOD/live cache policy and no cookie-forwarding are configured": 'networkCachingMs(): Int = if (isLive) 1_200 else 3_000' in activity and '"--no-http-forward-cookies"' in activity and ':no-http-forward-cookies' in activity,
    "LibVLC does not receive referer, origin, cookie or authorization headers": 'media.addOption(":http-referrer=' not in activity and 'media.addOption(":http-origin=' not in activity and 'media.addOption(":http-cookie=' not in activity and 'media.addOption(":http-authorization=' not in activity,
    "only a bounded, validated User-Agent is forwarded": 'validHeader(playlistAgent)' in activity and 'validHeader(preferredAgent)' in activity and ':http-user-agent=$agent' in activity,
    "source URL/credentials are not logged": 'PlaybackDiagnostics.record' in activity and 'url=' not in activity and 'username=' not in activity and 'password=' not in activity,
    "VLC fallback transfers position, speed, source/item identity and saved subtitle": all(x in mobile for x in ['EXTRA_POSITION_MS', 'EXTRA_PLAYBACK_SPEED', 'EXTRA_SOURCE_ID', 'EXTRA_ITEM_UID', 'EXTRA_SUBTITLE_PATH']),
    "VLC failure before playback preserves the previous resume point": "lastKnownPositionMs.takeIf { it > 0L }" in activity and "lastKnownPositionMs = startPositionMs" in activity,
    "VLC fallback preserves seek, play/pause, speed and timeline": all(x in activity for x in ['player.setTime(', 'player.setRate(speed)', 'player.isSeekable()', 'player.pause()', 'player.play()']),
    "LibVLC exposes in-player video, audio, subtitle and speed selection": all(x in activity for x in ['showVideoTracks', 'showAudioTracks', 'showSubtitleTracks', 'showPlaybackSpeeds', 'getVideoTracks()', 'getAudioTracks()', 'getSpuTracks()']),
    "LibVLC video touch controls are attached to an Activity-owned overlay": 'configureGestureControls(gestureSurface)' in activity and 'GestureDetector' in activity and 'MotionEvent.ACTION_MOVE' in activity,
    "VLC resumes after returning from background": 'resumeWhenForeground' in activity and 'override fun onStart()' in activity,
    "0x80001019 unsupported-setting uses a software-first Media3 retry before compatibility fallback": 'classification=unsupported_setting' in recovery and 'unsupported_setting_fast_path' in recovery and 'code == -2147479527' in diagnostics and '"default" -> if (unsupportedSetting) "software_first" else "hardware_first"' in recovery,
    "Media3 unsupported containers can use compatibility fallback while decode-format failures retry Media3 first": 'if (unsupportedContainer)' in recovery and 'if (codecFailure || unsupportedDecodeFormat)' in recovery and 'state.vlcFallbackRequested = true' in recovery and recovery.index('if (codecFailure || unsupportedDecodeFormat)') < recovery.index('if (blockVlcFallbackForBackground(state, error,', recovery.index('if (codecFailure || unsupportedDecodeFormat)')) ,
    "Media3 error recovery can still consume and launch the VLC compatibility route": 'takeVlcFallbackRequest(active)' in mobile and 'launchVlcFallback(active, source, item, kind, error)' in mobile,
    "encrypted Media3 cache-only offline media is not bypassed": 'cacheBackedOffline' in recovery and 'OFFLINE_CODEC_FALLBACK_BLOCKED' in recovery,
    "LGPL-2.1 and third-party notices ship with source and assets": (ROOT / 'licenses/LGPL-2.1.txt').is_file() and (ROOT / 'app/src/main/assets/licenses/LGPL-2.1.txt').is_file() and (ROOT / 'THIRD-PARTY-NOTICES.md').is_file(),
    "CI runs this fallback regression test": 'tests/check-0.10.77-vlc-engine-fallback.py' in workflow,
    "current release identity is 0.10.86 / code 181": 'versionName = "0.10.86"' in gradle and 'versionCode = 181' in gradle,
}
failed = [label for label, ok in checks.items() if not ok]
for label, ok in checks.items():
    print(("PASS" if ok else "FAIL") + ": " + label)
if failed:
    raise SystemExit("LibVLC fallback contract failed: " + "; ".join(failed))
print(f"PASS: {len(checks)}/{len(checks)} LibVLC fallback contracts")

#!/usr/bin/env python3
"""0.10.80 source contract for byte-range resume, HEVC choice, handoff and captions."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"

def read(relative: str) -> str:
    return (SRC / relative).read_text(encoding="utf-8")

gradle = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
network = read("provider/Network.kt")
resume = read("provider/ProgressiveResumePolicy.kt")
worker = read("data/OfflineDownloadWorker.kt")
factory = read("provider/IptvPlaybackFactory.kt")
recovery = read("ui/PlaybackRecoveryManager.kt")
mobile_player = read("ui/MobilePlayerActivity.kt")
vlc = read("ui/VlcFallbackActivity.kt")
appearance = read("ui/SubtitleAppearance.kt")
settings = read("ui/MobileSettingsActivity.kt")
overlay = read("ui/DownloadedSubtitleOverlay.kt")
player_activity = read("ui/PlayerActivity.kt")
decoder_pref = read("provider/PlayerDecoderPreference.kt")

checks = {
    "current source identity is 0.10.86 / 181": 'versionName = "0.10.86"' in gradle and "versionCode = 181" in gradle,
    "no-validator resumes request a bounded overlapping range": "DEFAULT_OVERLAP_BYTES = 64 * 1024L" in resume and 'requestHeaders["Range"] = "bytes=${resumePlan.rangeStart}-"' in network,
    "If-Range remains conditional on a saved stable validator": 'if (resumeValidator != null) requestHeaders["If-Range"] = resumeValidator' in network,
    "source-supplied Range headers are normalized to a single request range": 'requestHeaders.keys.filter { it.equals("Range", true) || it.equals("If-Range", true) }' in network,
    "206 response validates start, end, total and content length": "isUsableRangeWindow(" in network and "response.body.contentLength()" not in network and "body.contentLength()" in network,
    "overlap bytes must match the saved partial before appending": "overlapMatches(savedOverlap, remoteOverlap)" in network and "RandomAccessFile(file, \"r\")" in network,
    "resource validators are saved only after 206 overlap verification": network.index("overlapMatches(savedOverlap, remoteOverlap)") < network.index("onResourceInfo(responseEtag, responseLastModified, resourceTotalForInfo)", network.index("overlapMatches(savedOverlap, remoteOverlap)")),
    "full HTTP 200 recovery keeps the staging candidate and prefix comparison": "resumeCandidate" in network and "prefixMatches" in network and "Files.move(candidate.toPath(), staging.toPath(), StandardCopyOption.REPLACE_EXISTING)" in network,
    "worker records verified overlap and retries safe full-response recovery": "RANGE_RESUME_ACCEPTED_OVERLAP_VERIFIED" in worker and "RANGE_RESUME_FULL_RESPONSE_RETRY" in worker,
    "hardware-first selection explicitly demotes known software decoders": "hardwareDecoderRank" in factory and "isKnownSoftwareCodec" in factory and "return 3" in factory,
    "HEVC inventory records OEM/software codec capabilities": "MediaCodecList(MediaCodecList.ALL_CODECS)" in factory and "hevcDecoderInventory" in factory and "HEVC_DECODER_INVENTORY" in recovery,
    "Media3 startup threshold is tuned modestly without reducing rebuffer reserve": ".setBufferDurationsMs(if (live) 15_000 else 60_000, if (live) 45_000 else 90_000, if (live) 1_000 else 1_500, if (live) 3_000 else 8_000)" in factory,
    "LibVLC applies the central decoder policy and keeps separate live/VOD cache values": "PlayerDecoderPreference.applyTo(media, this)" in vlc and "networkCachingMs(): Int = if (isLive) 1_200 else 3_000" in vlc,
    "hardware is the default, software is selectable, and auto leaves LibVLC automatic": all(x in decoder_pref for x in ("const val HARDWARE = \"hardware\"", "const val SOFTWARE = \"software\"", "const val AUTO = \"auto\"", "getString(KEY, HARDWARE)", "HARDWARE -> media.setHWDecoderEnabled(true, true)", "SOFTWARE -> media.setHWDecoderEnabled(false, false)", "AUTO -> Unit")),
    "Media3-to-VLC handoff passes active track hints and local subtitle only when enabled": "selectedMedia3TrackHint(failed, C.TRACK_TYPE_AUDIO)" in mobile_player and "downloadedSubtitleOverlay?.isActive == true" in mobile_player,
    "VLC-to-Media3 handoff returns position, speed, audio and subtitle state": all(x in vlc for x in ("EXTRA_RESULT_POSITION_MS", "EXTRA_RESULT_PLAYBACK_SPEED", "EXTRA_RESULT_AUDIO_TRACK_LABEL", "EXTRA_RESULT_SUBTITLE_TRACK_STATE_KNOWN", "EXTRA_RESULT_SUBTITLE_TRACK_ENABLED")),
    "Media3 restores matching audio/subtitle choices after the new tracks arrive": "applyPendingPrimaryVlcTrackHints" in mobile_player and "TrackSelectionOverride" in mobile_player and "clearOverridesOfType(C.TRACK_TYPE_TEXT)" in mobile_player,
    "default subtitle appearance uses white text, subtle shadow and no background box": "fontSizeSp: Float = 18f" in appearance and "backgroundOpacityPercent: Int = 0" in appearance and "Color.WHITE" in appearance and "EDGE_TYPE_DROP_SHADOW" in appearance,
    "font, colour and opacity preferences are applied to Media3 captions": "setApplyEmbeddedStyles(false)" in appearance and "setApplyEmbeddedFontSizes(false)" in appearance and "setFixedTextSize" in appearance and "setBottomPaddingFraction(0.075f)" in appearance,
    "settings expose font size, background colour and transparency plus reset": all(x in settings for x in ("Font size", "Background colour", "Background opacity", "0% = transparent", "Reset to default")),
    "downloaded subtitles are bottom-aligned with configurable transparency": "Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL" in overlay and "bottomMargin = dp(28)" in overlay and "appearance.backgroundArgb" in overlay,
    "other Media3 player also applies shared caption appearance": "SubtitleAppearanceSettings.applyTo(subtitleView" in player_activity,
}
failed = [name for name, passed in checks.items() if not passed]
if failed:
    raise SystemExit("0.10.80 feature-contract failures:\n- " + "\n- ".join(failed))
print(f"PASS: {len(checks)}/{len(checks)} 0.10.80 resume, HEVC, player-handoff and subtitle-appearance contracts")

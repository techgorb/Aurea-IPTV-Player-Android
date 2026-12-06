#!/usr/bin/env python3
"""Regression contract for AUREA 0.10.80 native OTT UI and backend-neutral playback controls."""
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"

def read(path: str) -> str:
    return (APP / path).read_text(encoding="utf-8")

def check(message: str, condition: bool) -> None:
    global passed, total
    total += 1
    if condition:
        passed += 1
    else:
        failures.append(message)
    print(("PASS" if condition else "FAIL") + ": " + message)

failures: list[str] = []
passed = total = 0
gradle = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
manifest = (ROOT / "app/src/main/AndroidManifest.xml").read_text(encoding="utf-8")
workflow = (ROOT / ".github/workflows/android-phone-build.yml").read_text(encoding="utf-8")
phone_gate = (ROOT / "scripts/check-phone-regressions.ps1").read_text(encoding="ascii")
ui = read("ui/MobileUi.kt")
nav = read("ui/MobileNavigation.kt")
home = read("ui/MobileHomeActivity.kt")
live = read("ui/MobileLiveActivity.kt")
library = read("ui/MobileLibraryActivity.kt")
series = read("ui/MobileSeriesActivity.kt")
source = read("ui/MobileSourceActivity.kt")
source_manager = read("ui/MobileSourceManagerActivity.kt")
settings = read("ui/MobileSettingsActivity.kt")
downloads = read("ui/DownloadsActivity.kt")
details = read("ui/MobileVodDetailsActivity.kt")
player = read("ui/MobilePlayerActivity.kt")
vlc = read("ui/VlcFallbackActivity.kt")
recovery = read("ui/PlaybackRecoveryManager.kt")
factory = read("provider/IptvPlaybackFactory.kt")
decoder = read("provider/PlayerDecoderPreference.kt")
chrome = read("ui/UnifiedPlayerChrome.kt")
action_sheet = read("ui/PlayerActionSheet.kt")
choice_dialog = read("ui/MobileChoiceDialog.kt")
subtitle_appearance = read("ui/SubtitleAppearance.kt")
styles = (ROOT / "app/src/main/res/values/styles.xml").read_text(encoding="utf-8")
dialog_bg = (ROOT / "app/src/main/res/drawable/mobile_dialog_background.xml").read_text(encoding="utf-8")

checks = [
    ("release identity remains 0.10.86 / versionCode 181", 'versionName = "0.10.86"' in gradle and 'versionCode = 181' in gradle),
    ("Media3 and LibVLC dependency versions remain pinned", 'androidx.media3:media3-exoplayer:1.5.1' in gradle and 'org.videolan.android:libvlc-all:3.7.7' in gradle),
    ("shared native OTT palette includes Minimal Dark navy, aqua and ocean blue", all(x in ui for x in ('0xFF0B0D10', '0xFF83A9C4', '0xFFA6C5DA', '0xFF11151A', '0xFF253747', '0xFFDBE5EB'))),
    ("shared native primitives provide cards, buttons, inputs and labels", all(x in ui for x in ('fun card(', 'fun button(', 'fun primaryButton(', 'fun input(', 'fun label('))),
    ("navigation contains Home, Live, Movies, Series and Settings", all(x in nav for x in ('Destination("Home"', 'Destination("Live"', 'Destination("Movies"', 'Destination("Series"', 'Destination("Settings"'))),
    ("home retains source onboarding, global search and media rails", all(x in home for x in ('MobileSourceActivity::class.java', 'MobileUi.input', 'Search movies, series and channels', 'Recently added'))),
    ("source screen retains M3U, Xtream, Stalker and local playlist selection", all(x in source for x in ('SourceType.M3U', 'SourceType.XTREAM', 'SourceType.STALKER', 'ActivityResultContracts.OpenDocument', 'Choose local M3U file'))),
    ("source save and scan/import workflows remain wired", all(x in source for x in ('saveAndScan()', 'saveOnly()', 'CatalogRepository(db)', 'repository.scan(saved)', 'prepareStalkerVod', 'PlaylistUrls.parse'))),
    ("source manager retains edit, enable/disable, refresh and remove", all(x in source_manager for x in ('MobileSourceActivity::class.java', 'SourceRefreshWorker', 'refreshSourceNow', 'removeSource', 'SourceSelection'))),
    ("Live TV retains search, category filtering, channel preview and EPG", all(x in live for x in ('Search channels', 'showLiveCategoryMenu', 'openFullScreenPlayer', 'EPG', 'programme', 'channel'))),
    ("movie library retains search, sort, filters and details", all(x in library for x in ('MobileUi.input', 'search', 'MobileVodDetailsActivity', 'sort', 'category'))),
    ("series retains season menus, sorting and episode playback", all(x in series for x in ('showSeasonMenu', 'sortButton', 'episode', 'private fun play('))),
    ("details retain play, resume, favourite and download actions", all(x in details for x in ('launchPlayback', 'Start over', 'favourite', 'Download in AUREA'))),
    ("downloads retain queue controls, offline browsing and diagnostics", all(x in downloads for x in ('performAction', 'cancelItem', 'Downloaded movies', 'Downloaded series', 'showDownloadDebugLog'))),
    ("decoder settings use the shared branded choice dialog", all(x in settings for x in ('section(page,"VIDEO DECODER")', 'MobileChoiceDialog.show(this, "Video decoder"', 'PlayerDecoderPreference.SOFTWARE', 'PlayerDecoderPreference.AUTO', 'Hardware · default'))),
    ("choice dialog and player sheets use the OTT palette", all(x in choice_dialog for x in ('MobileUi.PANEL_RAISED', 'MobileUi.ACCENT', 'MobileUi.STROKE')) and all(x in action_sheet for x in ('MobileUi.PANEL_OVERLAY', '0x33253747', 'MobileUi.ACCENT')) and 'const val PANEL_OVERLAY = 0xF511151A.toInt()' in ui),
    ("native dialog and popup theme follows Minimal Dark", all(x in styles for x in ('MobileAlertDialogTheme', '#11151A', '#83A9C4')) and '#11151A' in dialog_bg and '#28313A' in dialog_bg),
    ("no WebView has been introduced into the native mobile screens", 'WebView' not in '\n'.join((ui, nav, home, live, library, series, source, source_manager, settings, downloads, details, player, vlc))),
]
for message, ok in checks:
    check(message, ok)

# Common player interface: the same exact control view and action-sheet renderer are hosted by both engines.
check("Media3 and LibVLC instantiate the same UnifiedPlayerChrome", 'UnifiedPlayerChrome(' in player and 'UnifiedPlayerChrome(' in vlc)
check("Media3 and LibVLC instantiate the same PlayerActionSheet", 'PlayerActionSheet(this, root)' in player and 'PlayerActionSheet(this, root)' in vlc)
check("one shared chrome defines title, transport, seek and every quick action", all(x in chrome for x in ('onPlayPause', 'onSeekBackward', 'onSeekForward', 'onAudio', 'onSubtitles', 'onSpeed', 'onAspectRatio', 'onMore', 'seekBar', 'playPauseButton')))
check("subtitle and aspect-ratio controls are directly visible in the shared chrome", 'button("CC"' in chrome and 'button("▭' in chrome and 'button("⋯"' in chrome)
check("both backends use the same custom sheet instead of platform player popups", all(x in player for x in ('playerActionSheet.show(', 'playerActionSheet.addItems(')) and all(x in vlc for x in ('playerActionSheet.show(', 'playerActionSheet.addItems(')) and 'PopupMenu' not in player and 'PopupMenu' not in vlc)
check("engine transition suppresses activity animation in both directions", 'overridePendingTransition(0, 0)' in player and vlc.count('overridePendingTransition(0, 0)') >= 2)
check("player information sheets do not expose the active backend", '"Engine" to' not in player and '"Engine" to' not in vlc and 'LibVLC 3.7.7' not in player + vlc)
check("backend transition status text remains generic", 'Trying another way to play' not in vlc and 'Connecting to stream…' not in vlc and 'Connecting…' in vlc and 'Connecting…' in player)

# VLC-first routing and shared decoder preference.
check("LibVLC is first for eligible ordinary playback", 'launchPrimaryVlc(' in player and 'primaryAttempt = true' in player and '!encryptedCacheOnly' in player and '!backgroundAllowed' in player)
check("Media3 remains automatic fallback after VLC failure", 'RESULT_RETRY_WITH_MEDIA3' in player and 'returnToMedia3("startup_timeout")' in vlc and 'returnToMedia3("libvlc_media_error")' in vlc)
check("protected encrypted-cache and background sessions retain Media3", '!backgroundAllowed' in player and '!encryptedCacheOnly' in player and 'cacheBackedOffline' in recovery)
check("Hardware is the persisted default and enables LibVLC hardware decoding", 'getString(KEY, HARDWARE)' in decoder and 'HARDWARE -> media.setHWDecoderEnabled(true, true)' in decoder)
check("Software and Auto have distinct decoder policies", 'SOFTWARE -> media.setHWDecoderEnabled(false, false)' in decoder and 'AUTO -> Unit' in decoder)
check("Media3 uses the same preference without filtering codec candidates", 'PlayerDecoderPreference.media3Order(appContext)' in factory and 'available.sortedBy' in factory and 'MediaCodecSelector.DEFAULT.getDecoderInfos' in factory)
check("primary and alternate VLC media both apply decoder preference", vlc.count('PlayerDecoderPreference.applyTo(media, this)') >= 2)

# Player controls, gestures, menus and subtitle services on both backends.
check("VLC gesture surface is Activity-owned above its replaceable video surface", vlc.index('videoHost.addView(videoLayout') < vlc.index('videoHost.addView(gestureSurface') < vlc.index('UnifiedPlayerChrome(') and 'configureGestureControls(gestureSurface)' in vlc)
check("VLC gestures handle taps and double taps", all(x in vlc for x in ('onSingleTapConfirmed', 'onDoubleTap', 'surface.performClick()', 'toggleControls()')))
check("VLC gestures support seek, live channel zap, brightness and volume", all(x in vlc for x in ('seekToGestureTarget()', 'switchLiveChannel(', 'screenBrightness = level', 'setStreamVolume(AudioManager.STREAM_MUSIC')))
check("Media3 gestures support tap, double-tap, horizontal seek and vertical controls", all(x in player for x in ('GestureDetector', 'onSingleTapConfirmed', 'onDoubleTap', 'MotionEvent.ACTION_MOVE', 'seekBy(')))
check("shared chrome routes play/pause, skip, channels and all menu callbacks", all(x in chrome for x in ('callbacks.onPlayPause()', 'callbacks.onSeekBackward()', 'callbacks.onSeekForward()', 'callbacks.onPreviousChannel()', 'callbacks.onNextChannel()', 'callbacks.onAudio)', 'callbacks.onSubtitles)', 'callbacks.onSpeed)', 'callbacks.onAspectRatio)', 'callbacks.onMore)')))
check("VLC and Media3 both expose custom audio track selection", 'showAudioTracks(' in vlc and 'showTrackChoices(C.TRACK_TYPE_AUDIO' in player and 'PlayerActionSheet.Item' in vlc)
check("VLC and Media3 expose OpenSubtitles in the first subtitle actions", 'PlayerActionSheet.Item("OpenSubtitles"' in vlc and 'PlayerPanelChoice("OpenSubtitles"' in player)
check("VLC and Media3 preserve local subtitle import and subtitle-off", 'subtitleFilePicker.launch' in vlc and 'subtitleFilePicker.launch' in player and 'Subtitles off' in vlc and 'Subtitles off' in player)
check("both subtitle panels put Off and the red downloaded-subtitle delete action beside the saved item", 'PlayerActionSheet.Item("Subtitles off"' in vlc and 'trailingAction = { removeSavedSubtitle() }' in vlc and 'Delete downloaded subtitle' in vlc and 'trailingAction = { removeDownloadedSubtitle() }' in player and 'Delete downloaded subtitle' in player and 'setTextColor(MobileUi.DANGER)' in action_sheet)
check("OpenSubtitles search/download remains available in both player paths", 'OpenSubtitlesClient.search(' in vlc and 'OpenSubtitlesClient.download(' in vlc and 'OpenSubtitlesClient.search(' in player and 'OpenSubtitlesClient.download(' in player)
check("OpenSubtitles is the first action in both subtitle menus", 'PlayerActionSheet.Item("OpenSubtitles"' in vlc and 'PlayerPanelChoice("OpenSubtitles"' in player)
check("OpenSubtitles search has keyboard submit and compact IME options", 'IME_ACTION_SEARCH' in player and 'IME_ACTION_DONE' in player and 'IME_FLAG_NO_EXTRACT_UI' in player and 'searchButton.performClick()' in player)
check("subtitle search is hosted by the common branded action sheet", 'showSharedPlayerSheet("OpenSubtitles"' in player and 'playerActionSheet.addCustom(resultsList, 3)' in player and 'showPlayerSheet("OpenSubtitles"' in vlc)
check("aspect ratio is available directly and in options on both players", 'button("▭' in chrome and 'showAspectRatioMenu()' in vlc and 'showAspectRatioMenu()' in player and 'setAspectRatio(index)' in vlc and 'setAspectRatio(index)' in player and 'aspectModes' in vlc and 'ratioModes' in player)
check("both engines expose playback speed, subtitle timing and stream information", all(x in vlc for x in ('showPlaybackSpeeds', 'showSubtitleSync', 'showStreamInformation')) and all(x in player for x in ('showPlaybackSpeedChoices', 'showSubtitleSyncFloater', 'showPlayerInfoPanel')))
check("VLC options include the same menu categories as Media3", all(x in vlc for x in ('PlayerActionSheet.Item("Audio"', 'PlayerActionSheet.Item("Subtitles"', 'PlayerActionSheet.Item("Playback speed"', 'PlayerActionSheet.Item("Aspect ratio', 'PlayerActionSheet.Item("Stream information')) and all(x in player for x in ('PlayerActionSheet.Item("Audio"', 'PlayerActionSheet.Item("Subtitles"', 'PlayerActionSheet.Item("Playback speed"', 'PlayerActionSheet.Item("Aspect ratio', 'PlayerActionSheet.Item("Stream information')))
check("aspect modes match across VLC and Media3", 'listOf("Auto", "16:9", "4:3", "21:9")' in vlc and 'listOf("Auto", "16:9", "4:3", "21:9")' in player)
check("decoder preferences are selectable with a branded dialog rather than a system list", 'MobileChoiceDialog.show(this, "Video decoder"' in settings and 'setSingleChoiceItems' not in settings)
check("subtitle style defaults to white text, shadow, transparent background and 18sp", 'fontSizeSp: Float = 18f' in subtitle_appearance and 'backgroundOpacityPercent: Int = 0' in subtitle_appearance and 'Color.WHITE' in subtitle_appearance and 'CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW' in subtitle_appearance and 'setBottomPaddingFraction(0.075f)' in subtitle_appearance)
check("subtitle appearance offers the clean default reset label", 'Reset to default' in settings and 'Reset to default' in player + vlc)
check("visible app copy excludes chat-derived wording", not any(x in (settings + player + vlc + chrome).lower() for x in ('netflix', 'chatgpt', 'support conversation', 'paste this into chat')))
check("subtitle settings use a plain default reset and no conversation-specific wording", 'Reset to default' in settings and 'Reset to Netflix' not in settings and 'Default captions use white text, a subtle shadow' not in settings)
check("player gesture and menu surfaces are not Android default PopupMenu controls", 'PopupMenu' not in player and 'PopupMenu' not in vlc and 'setSingleChoiceItems' not in player + vlc)

# Preserve handoff state and source/provider safety.
check("VLC transfers position, identity, speed and selected track information to Media3", all(x in vlc for x in ('EXTRA_RESULT_POSITION_MS', 'EXTRA_RESULT_ITEM_UID', 'EXTRA_RESULT_PLAYBACK_SPEED', 'EXTRA_RESULT_AUDIO_TRACK_LABEL', 'EXTRA_RESULT_VIDEO_TRACK_LABEL', 'EXTRA_RESULT_SUBTITLE_TRACK_LABEL')))
check("Media3 restores matching audio, video and subtitle tracks after VLC handoff", all(x in player for x in ('pendingVlcAudioTrackLabel', 'pendingVlcVideoTrackLabel', 'pendingVlcSubtitleTrackLabel', 'C.TRACK_TYPE_VIDEO', 'C.TRACK_TYPE_AUDIO', 'C.TRACK_TYPE_TEXT')))
check("Media3-to-VLC handoff carries selected video/audio/subtitle state", all(x in player for x in ('EXTRA_VIDEO_TRACK_LABEL', 'EXTRA_AUDIO_TRACK_LABEL', 'EXTRA_SUBTITLE_TRACK_LABEL', 'selectedMedia3TrackHint')))
check("live channel switching enforces schemes and source HTTP permission", all(x in vlc for x in ('source.allowInsecureHttp', 'scheme in setOf("https", "rtsp", "rtsps")', 'scheme == "http" && source.allowInsecureHttp')))
check("live channel zap clears old track and downloaded subtitle hints", all(x in vlc for x in ('EXTRA_AUDIO_TRACK_LANGUAGE, "")', 'EXTRA_VIDEO_TRACK_LANGUAGE, "")', 'EXTRA_SUBTITLE_TRACK_LANGUAGE, "")', 'intent.removeExtra(EXTRA_SUBTITLE_PATH)')))
check("VLC gestures and timers are lifecycle-cleaned", all(x in vlc for x in ('handler.removeCallbacks(gestureHintHide)', 'resumeWhenForeground', 'override fun onStart()', 'override fun onStop()')))

# Core implementation files must remain present; their behavior is covered by the long-standing tests.
for rel in ('data/TvDatabase.kt', 'data/CatalogRepository.kt', 'provider/XtreamProvider.kt', 'provider/StalkerProvider.kt', 'data/OfflineDownloadWorker.kt'):
    check(f"core workflow remains present: {rel}", (APP / rel).is_file())
check("new UI/backend contract is registered in CI", 'tests/check-0.10.80-ott-ui-vlc-controls.py' in workflow)
check("Windows stage-7 preflight requires shared player chrome and gesture checks", 'check-0.10.80-ott-ui-vlc-controls.py' in phone_gate and 'UnifiedPlayerChrome' in phone_gate and 'configureGestureControls' in phone_gate)

xml_files = list((ROOT / 'app/src/main/res').rglob('*.xml'))
xml_errors = []
for path in xml_files:
    try:
        ET.parse(path)
    except ET.ParseError as exc:
        xml_errors.append(f'{path.relative_to(ROOT)}: {exc}')
check(f'all {len(xml_files)} Android XML resources parse', not xml_errors)
if xml_errors:
    for item in xml_errors:
        print('  ' + item)

if failures:
    raise SystemExit(f'OTT UI/VLC controls regression contract failed: {len(failures)} failure(s)')
print(f'PASS: {passed}/{total} native UI, unified player, engine, gesture and resource contracts')

#!/usr/bin/env python3
"""Guards the Windows phone preflight against stale resume/subtitle assertions."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"
preflight = (ROOT / "scripts/check-phone-regressions.ps1").read_text(encoding="utf-8")
network = (SRC / "provider/Network.kt").read_text(encoding="utf-8")
resume_policy = (SRC / "provider/ProgressiveResumePolicy.kt").read_text(encoding="utf-8")
worker = (SRC / "data/OfflineDownloadWorker.kt").read_text(encoding="utf-8")
settings = (SRC / "ui/MobileSettingsActivity.kt").read_text(encoding="utf-8")
appearance = (SRC / "ui/SubtitleAppearance.kt").read_text(encoding="utf-8")
subtitle_optin_py = ROOT / "tests/check-0.10.80-subtitle-opt-in.py"
subtitle_optin_ps1 = ROOT / "tests/check-0.10.80-subtitle-opt-in.ps1"
build_batch = (ROOT / "BUILD-IPTV-PLAYER-WINDOWS.bat").read_text(encoding="utf-8")
overlay = (SRC / "ui/DownloadedSubtitleOverlay.kt").read_text(encoding="utf-8")
vlc = (SRC / "ui/VlcFallbackActivity.kt").read_text(encoding="utf-8")
player = (SRC / "ui/MobilePlayerActivity.kt").read_text(encoding="utf-8")
chrome = (SRC / "ui/UnifiedPlayerChrome.kt").read_text(encoding="utf-8")
action_sheet = (SRC / "ui/PlayerActionSheet.kt").read_text(encoding="utf-8")
diagnostics = (SRC / "ui/PlaybackDiagnostics.kt").read_text(encoding="utf-8")
service = (SRC / "ui/PlaybackKeepAliveService.kt").read_text(encoding="utf-8")
backend_policy = (SRC / "provider/PlaybackBackendPolicy.kt").read_text(encoding="utf-8")
redirect_policy = (SRC / "provider/ProviderMediaRedirectPolicy.kt").read_text(encoding="utf-8")
redirect_interceptor = (SRC / "provider/ProviderMediaRedirectInterceptor.kt").read_text(encoding="utf-8")
playback_factory = (SRC / "provider/IptvPlaybackFactory.kt").read_text(encoding="utf-8")
provider_routing_py = ROOT / "tests/check-0.10.82-provider-routing.py"
provider_routing_workflow = ".github/workflows/android-phone-build.yml"
provider_routing_ps1 = ROOT / "tests/check-0.10.82-provider-routing.ps1"
windows_build = (ROOT / "BUILD-IPTV-PLAYER-WINDOWS.bat").read_text(encoding="ascii")

checks = {
    "R4.16 provider routing tests are wired into CI, Windows stage 7 and its PowerShell gate": (
        provider_routing_py.is_file()
        and provider_routing_ps1.is_file()
        and "check-0.10.82-provider-routing.py" in (ROOT / provider_routing_workflow).read_text(encoding="utf-8")
        and "check-0.10.82-provider-routing.py" in preflight
        and "check-0.10.82-provider-routing.ps1" in preflight
        and '".\\tests\\check-0.10.82-provider-routing.ps1"' in windows_build
    ),
    "Media3 uses the redirect-safe OkHttp source with no automatic redirect forwarding": (
        "OkHttpDataSource.Factory(mediaHttpClient)" in playback_factory
        and "ProviderMediaRedirectInterceptor" in playback_factory
        and ".followRedirects(false)" in playback_factory
    ),
    "Cross-origin media redirects retain safe headers and drop account secrets": (
        "headersForRedirect" in redirect_policy
        and "x-user-agent" in redirect_policy
        and "Cookie" not in redirect_policy
        and "Authorization" not in redirect_policy
        and "visited" in redirect_interceptor
        and "maxRedirects" in redirect_interceptor
    ),
    "LibVLC is used only for User-Agent-only HTTP requests and source UA is merged": (
        'libVlcHttpHeaders = setOf("user-agent")' in backend_policy
        and "PlaybackBackendPolicy.canUseLibVlc" in player
        and "PlaybackBackendPolicy.withSourceHeaders" in player
        and "http-referrer" not in vlc
    ),
    "Windows preflight uses the resume plan range start": re.search(
        r'requestHeaders\["Range"\]\s*=\s*"bytes=\$\{resumePlan\.rangeStart\}-"', network
    ),
    "Windows preflight requires a bounded overlap policy": re.search(
        r"DEFAULT_OVERLAP_BYTES\s*=\s*64\s*\*\s*1024L", resume_policy
    ),
    "Windows preflight requires conditional If-Range": re.search(
        r'if\s*\(resumeValidator\s*!=\s*null\)\s*requestHeaders\["If-Range"\]\s*=\s*resumeValidator', network
    ),
    "Windows preflight checks Content-Range start and complete response window": all(
        token in network for token in ("isExpectedRangeStart(resumePlan, rangeStart)", "isUsableRangeWindow(")
    ),
    "Windows preflight verifies overlap bytes before append": all(
        token in network for token in (
            "readSavedRange(staging, resumePlan.rangeStart, overlapCount)",
            "overlapMatches(savedOverlap, remoteOverlap)",
            "verifiedOverlapBytes = overlapCount.toLong()",
        )
    ),
    "Windows preflight protects old partial through full-response comparison": all(
        token in network for token in (
            "resumeCandidate", "reconcileFullResponse", "prefixMatches",
            "Files.move(candidate.toPath(), staging.toPath(), StandardCopyOption.REPLACE_EXISTING)",
        )
    ),
    "Windows preflight validates the overlap strategy in its own source gate": all(
        token in preflight for token in (
            "$rangeRequestUsesPlan", "$validatorHeaderIsConditional", "$rangeResponseIsValidated",
            "$overlapIsVerifiedBeforeAppend", "$fullResponseKeepsOldPartialUntilVerified",
        )
    ),
    "worker distinguishes verified resume, ignored Range and changed media": all(
        token in worker for token in (
            "RANGE_RESUME_ACCEPTED_OVERLAP_VERIFIED", "RANGE_200_FULL_RESPONSE_PREFIX_VERIFY_PENDING",
            "RANGE_UNSUPPORTED_RESTART_FROM_ZERO", "RANGE_200_SOURCE_CHANGED_SAFE_RESTART",
            "sourceChanged=true prefixMatches=false",
        )
    ),
    "worker documents safe full-response restart and preserved partial": all(
        token in worker for token in (
            "fullResponseRestartedFromByteZero=true", "savedPartialPreservedForPrefixVerification=true",
            "The complete response is being downloaded from byte 0 while the saved partial is protected and checked",
        )
    ),
    "subtitle preflight follows the actual Background opacity label": "Background opacity" in settings,
    "SubtitleAppearance uses explicit AndroidX Media3 UnstableApi opt-in": all(
        token in appearance for token in (
            "import androidx.annotation.OptIn\n",
            "import androidx.media3.common.util.UnstableApi\n",
            "@OptIn(UnstableApi::class)\n    fun applyTo("
        )
    ) and "import kotlin.OptIn" not in appearance,
    "permanent Python Lint regression is included": subtitle_optin_py.is_file(),
    "Windows PowerShell Lint regression uses .NET path/file APIs": (
        subtitle_optin_ps1.is_file()
        and "[System.IO.File]::Exists($sourcePath)" in subtitle_optin_ps1.read_text(encoding="utf-8")
        and "Test-Path -LiteralPath $sourcePath" not in subtitle_optin_ps1.read_text(encoding="utf-8")
    ),
    "12-stage batch runs the dedicated subtitle Lint preflight": "tests\\check-0.10.80-subtitle-opt-in.ps1" in build_batch,
    "Windows stage-7 preflight requires matching neutral status across backend transitions": (
        "$recoveryManager -notmatch 'Connecting'" in preflight
        and "$vlcActivity -notmatch 'text = \"Connecting'" in preflight
        and "Connecting to stream" in preflight
    ),
    "Windows stage-7 preflight protects background and cache-only recovery": all(
        token in preflight for token in ("blockVlcFallbackForBackground", r"BackgroundPlaybackPreferences\.enabled", "VLC_FALLBACK_BLOCKED_BACKGROUND", "activeOfflineCacheId", "val offlineCacheId: String")
    ),
    "Windows stage-7 preflight enforces Media3 alternate-decoder recovery before protected-session fallback blocks": all(
        token in preflight for token in (r"codecFailure \|\| unsupportedDecodeFormat", "reason=cache_only_decoder_modes_exhausted", "unsupported_setting_fast_path", "decoderModesExhausted")
    ),
    "Windows stage-7 preflight guards the shared themed VLC action sheet": all(
        token in preflight for token in (
            "GetSourceBlock $vlcActivity", "$vlcAdvancedMenu",
            r'PlayerActionSheet\.Item\("Audio"',
            r'PlayerActionSheet\.Item\("Subtitles"',
            r'PlayerActionSheet\.Item\("Stream information"',
            "shared themed action sheet",
        )
    ),
    "Windows stage-7 source readers explicitly decode UTF-8 so Unicode heart badges are not corrupted by PowerShell 5.1 ANSI defaults": (
        "[System.IO.File]::ReadAllText((Join-Path $src $relative), [System.Text.Encoding]::UTF8)" in preflight
        and "[System.IO.File]::ReadAllText((Join-Path $root $relative), [System.Text.Encoding]::UTF8)" in preflight
        and "Get-Content" not in preflight
        and "$heartGlyph = [string][char]0x2665" in preflight
        and "$outlineHeartGlyph = [string][char]0x2661" in preflight
    ),
    "Windows stage-7 LibVLC action-sheet guard matches the current Aspect ratio label and Media3 categories": (
        r'PlayerActionSheet\.Item\("Aspect ratio' in preflight
        and "PlayerActionSheet.Item(\"Picture size" not in preflight
        and 'PlayerActionSheet.Item("Aspect ratio · ${aspectModes[aspectModeIndex]}"' in vlc
        and 'PlayerActionSheet.Item("Aspect ratio · ${ratioModes[ratioIndex]}"' in player
        and 'showPlayerSheet("Player options", "Playback settings")' in vlc
        and "playerActionSheet.addItems(items)" in vlc
    ),
    "Windows stage-7 safely extracts Kotlin source blocks without Substring(-1) crashes when a method moves": (
        "function GetSourceBlock([string]$text, [string]$startToken, [string]$endToken)" in preflight
        and "$vlcAdvancedMenu = GetSourceBlock $vlcActivity 'private fun showAdvancedControls' 'private fun showVideoTracks'" in preflight
        and "$mobileSubtitleMenu = GetSourceBlock $player 'private fun showSubtitleMenu' 'private fun importPhoneSubtitle'" in preflight
        and "$mobileSubtitleSearch = GetSourceBlock $player 'private fun showSubtitleSearchPanel' 'private fun closeSubtitleSearchPanel'" in preflight
        and "$onStopStart = $player.IndexOf('override fun onStop()'" in preflight
    ),
    "Windows stage-7 preflight requires OpenSubtitles on both player paths and clean keyboard search": all(
        token in preflight for token in (
            "$mobileSubtitleMenu", "$mobileSubtitleSearch", r'PlayerPanelChoice\("OpenSubtitles"',
            r'PlayerActionSheet\.Item\("OpenSubtitles"', "IME_ACTION_SEARCH", r'searchButton\.performClick'
        )
    ),
    "subtitle settings retain white shadowed text and transparent default background": all(
        token in appearance for token in ("fontSizeSp: Float = 18f", "backgroundOpacityPercent: Int = 0", "Color.WHITE", "EDGE_TYPE_DROP_SHADOW")
    ),
    "subtitle preflight still requires user controls and a plain reset label": all(
        token in settings for token in ("Font size", "Background colour", "Background opacity", "0% = transparent", "100% = solid background", "Reset to default")
    ),
    "both subtitle renderers apply saved background opacity": "appearance.backgroundArgb" in overlay and "freetype-background-opacity" in vlc,
    "player handoff restores matching VLC track hints": "applyPendingPrimaryVlcTrackHints" in player,
    "stage [7/12] rejects a missing Android TextView import": all(
        token in preflight for token in (
            "$textViewImportRegression", "android\\.widget\\.TextView", "ArrayList<TextView>", "TextView\\(this\\)"
        )
    ),
    "permanent Kotlin import regression test is included":
        (ROOT / "tests/check-0.10.80-kotlin-imports.py").is_file(),
    "MobileSettingsActivity TextView import is present":
        "import android.widget.TextView\n" in settings,
    "playback diagnostics redact arbitrary URLs and credential-like values": all(
        token in diagnostics for token in ("URL_PATTERN", "CREDENTIAL_PATTERN", "sanitizeNote(note)", "sanitizeNote(diagnostic)", "private fun sanitizeReport(value: String)", "let(::sanitizeReport)", "URL_REDACTED", "REDACTED")
    ),
    "diagnostics are copyable from the clean Settings label": all(
        token in settings for token in ("Copy diagnostics", "PlaybackDiagnostics.read(this)", "ClipboardManager", "ClipData.newPlainText")
    ),
    "both player paths offer subtitle Off and a red adjacent downloaded-subtitle delete action": (
        re.search(r'PlayerPanelChoice\("(?:Off|Subtitles off)"', player) is not None
        and "trailingAction = { removeDownloadedSubtitle() }" in player
        and "Delete downloaded subtitle" in player
        and re.search(r'PlayerActionSheet\.Item\("Subtitles off"', vlc) is not None
        and "trailingAction = { removeSavedSubtitle() }" in vlc
        and "Delete downloaded subtitle" in vlc
        and "setTextColor(MobileUi.DANGER)" in action_sheet
    ),
    "aspect-ratio control is a member of the shared bottom action row": all(
        token in chrome for token in (
            'aspectButton = button("▭"',
            "listOf(audioButton, subtitlesButton, speedButton, aspectButton, moreButton, fullscreenButton)",
            "actions.addView(action,",
            "bottomShade.addView(actions",
            "bottomControls.addView(bottomShade",
            "overlay.addView(bottomControls",
        )
    ),
    "both engines bind callbacks into the same shared player chrome": all(
        token in chrome for token in (
            'button("CC"', "callbacks.onSubtitles", 'button("▭', "callbacks.onAspectRatio", "onToggleFullscreen", "onToggleRotationLock",
        )
    ) and "playerChrome = UnifiedPlayerChrome(" in player and "playerChrome = UnifiedPlayerChrome(" in vlc,
    "bottom-row placement is validated through the shared chrome hierarchy": (
        "bottomControls.addView(bottomShade" in chrome and "overlay.addView(bottomControls" in chrome
        and "Gravity.BOTTOM" not in vlc
    ),
    "owner-safe service teardown is protected independently of the visual layout": all(
        token in (SRC / "ui/PlaybackKeepAliveService.kt").read_text(encoding="utf-8") for token in (
            "private fun stopIfOwnerStillCurrent(owner: Player)", "PlayerBackgroundRuntime.releaseIf(owner)",
            "stopIfOwnerStillCurrent(player)", "if (active != null && active !== owner)",
        )
    ),
    "PowerShell diagnostics regex matches Settings copy action": re.search(
        r'MobileUi\.button\(this, \"Copy diagnostics\"', settings
    ) is not None and "PlaybackDiagnostics.read(this)" in settings and "ClipboardManager" in settings,
    "VLC activity is loaded before the Windows gate first checks its subtitle rows": (
        preflight.index("$vlcActivity = ReadSource 'ui\\VlcFallbackActivity.kt'")
        < preflight.index("$vlcActivity -notmatch 'PlayerActionSheet\\.Item")
    ),
    "PowerShell subtitle regex matches Off and red downloaded-item action on both backends": (
        re.search(r'PlayerPanelChoice\("(Off|Subtitles off)"', player) is not None
        and re.search(r'trailingAction = \{ removeDownloadedSubtitle\(\) \}', player) is not None
        and "Delete downloaded subtitle" in player
        and re.search(r'PlayerActionSheet\.Item\("Subtitles off"', vlc) is not None
        and re.search(r'trailingAction = \{ removeSavedSubtitle\(\) \}', vlc) is not None
        and "Delete downloaded subtitle" in vlc
        and re.search(r'setTextColor\(MobileUi\.DANGER\)', action_sheet) is not None
    ),
    "PowerShell aspect-control regex matches shared bottom row": re.search(
        r'(?s)val actions = LinearLayout.*?aspectButton = button\(.*?'
        r'listOf\(audioButton, subtitlesButton, speedButton, aspectButton, moreButton, fullscreenButton\)\.forEach.*?'
        r'actions\.addView\(action.*?bottomShade\.addView\(actions.*?'
        r'bottomControls\.addView\(bottomShade.*?overlay\.addView\(bottomControls', chrome
    ) is not None,
    "PowerShell shared-player regex matches both engines and generic transition status": (
        re.search(r'button\(\"CC\"', chrome) is not None
        and re.search(r'aspectButton = button\(', chrome) is not None
        and re.search(r'(?s)button\(\"CC\".*?callbacks\.onSubtitles', chrome) is not None
        and re.search(r'(?s)aspectButton = button\(.*?callbacks\.onAspectRatio', chrome) is not None
        and "playerChrome = UnifiedPlayerChrome(" in player
        and "playerChrome = UnifiedPlayerChrome(" in vlc
        and "PlayerActionSheet(this, root)" in player
        and "PlayerActionSheet(this, root)" in vlc
        and "Connecting" in (SRC / "ui/PlaybackRecoveryManager.kt").read_text(encoding="utf-8")
        and "Connecting to stream" not in vlc
    ),
    "Windows stage-7 preflight protects background service decoder recovery and owner/cache retention": all(
        token in preflight for token in (
            r"PlaybackRecoveryManager\.takeSoftwareFallbackRequest\(failed\)",
            r"decoder_mode_pending_\$\{active\.source\.id\}",
            r"retryBackgroundMedia3Decoder\(failed\)",
            r"offlineCacheId = active\.offlineCacheId\.takeIf",
            r"offlineFilePlayback = active\.offline && active\.offlineCacheId\.isBlank",
        )
    ) and all(
        token in service for token in (
            "PlaybackRecoveryManager.takeSoftwareFallbackRequest(failed)",
            "retryBackgroundMedia3Decoder(failed)",
            "PlayerBackgroundRuntime.keep(",
            "attachSession(replacement)",
        )
    ),
    "Windows stage-7 preflight protects alternate Live TV format decoder-state cleanup": all(
        token in preflight for token in (
            "cancelDecoderRetryForAlternateLiveFormat", "DECODER_ALTERNATE_FALLBACK_CANCELLED",
            r"PlayerBackgroundRuntime\.updateResolvedUrl\(active,\s*resolvedPlaybackUrl\)",
        )
    ) and all(
        token in (SRC / "ui/PlaybackRecoveryManager.kt").read_text(encoding="utf-8")
        for token in ('val pendingKey = "decoder_mode_pending_${state.source.id}"', ".remove(pendingKey)")
    ),
    "PowerShell stage-7 service regexes match the actual Media3 background rebuild implementation": all(
        re.search(pattern, service) is not None for pattern in (
            r"PlaybackRecoveryManager\.takeSoftwareFallbackRequest\(failed\)",
            r"decoder_mode_pending_\$\{active\.source\.id\}",
            r"retryBackgroundMedia3Decoder\(failed\)",
            r"IptvPlaybackFactory\.create\(",
            r"offlineCacheId = active\.offlineCacheId\.takeIf",
            r"offlineFilePlayback = active\.offline && active\.offlineCacheId\.isBlank\(\)",
            r"PlayerBackgroundRuntime\.keep\(",
            r"attachSession\(replacement\)",
            r"recoveryScope\.cancel\(\)",
            r"BackgroundPlaybackPreferences\.enabled\(context, active\.source\.id, active\.kind, active\.item\.categoryId\)",
        )
    ),
    "PowerShell stage-7 recovery regexes match Media3 software retry and background guards": all(
        re.search(pattern, (SRC / "ui/PlaybackRecoveryManager.kt").read_text(encoding="utf-8")) is not None
        for pattern in (
            r"if \(codecFailure \|\| unsupportedDecodeFormat\)",
            r"BackgroundPlaybackPreferences\.enabled\(state\.context,\s*state\.source\.id,\s*state\.item\.kind,\s*state\.item\.categoryId\)",
            r"reason=cache_only_decoder_modes_exhausted",
            r"decoderModesExhausted=true",
            r"unsupportedSetting\) \"software_first\"",
            r"DECODER_ALTERNATE_FALLBACK_CANCELLED",
        )
    ),
    "PowerShell stage-7 live-format regexes match the actual retry cancellation and URL retention": all(
        re.search(pattern, player) is not None for pattern in (
            r"if \(tryNextLiveFormat\(\)\) \{",
            r"cancelDecoderRetryForAlternateLiveFormat\(active\)",
            r"PlayerBackgroundRuntime\.updateResolvedUrl\(active,\s*resolvedPlaybackUrl\)",
        )
    ),
    "background service only starts from refresh when the active content type permits it": (
        "val active = PlayerBackgroundRuntime.snapshot() ?: return" in service
        and "if (!BackgroundPlaybackPreferences.enabled(context, active.source.id, active.kind, active.item.categoryId)) return" in service
        and "recoveryScope.cancel()" in service
    ),
    "PowerShell tuned-cache and owner-teardown gate matches the retained implementation": (
        "networkCachingMs(): Int = if (isLive) 1_200 else 3_000" in vlc
        and "bottomControls.addView(bottomShade" in chrome
        and "overlay.addView(bottomControls, LinearLayout.LayoutParams(-1, -2))" in chrome
        and "private fun stopIfOwnerStillCurrent(owner: Player)" in (SRC / "ui/PlaybackKeepAliveService.kt").read_text(encoding="utf-8")
    ),
    "stage-7 preflight now checks independent source/category background overrides": all(
        token in preflight for token in (
            "$backgroundPreferences", "addBackgroundCategoryOverrides", "Following default",
            "stopForCategory", r"PlayerBackgroundRuntime\.setPlayerUiVisible"
        )
    ) and all(token in (SRC / "data/BackgroundPlaybackPreferences.kt").read_text(encoding="utf-8")
              for token in ("fun setCategoryOverride", "fun clearCategoryOverride", "fun categoryOverrides")),
    "stage-7 preflight checks MediaLibraryService Android Auto live browsing and transport controls": all(
        token in preflight for token in (
            "MediaLibraryService", r"MediaLibrarySession\.Builder", "onGetLibraryRoot", "onGetChildren",
            "COMMAND_SEEK_TO_NEXT", "COMMAND_SEEK_TO_PREVIOUS", "COMMAND_SEEK_FORWARD", "COMMAND_SEEK_BACK",
            r"setSeekBackIncrementMs\(10_000L\)", r"media3-session:1\.5\.1"
        )
    ) and all(token in service for token in ("requestLiveChannelStep(1)", "requestLiveChannelStep(-1)", "MediaLibraryService")),
    "stage-7 preflight checks cross-season auto-next in every player owner and backup compatibility": all(
        token in preflight for token in (
            "AutoNextEpisodeResolver", "stalkerSeasons", "stalkerEpisodePages", r"SeasonEpisodeOrder\.nextAfter",
            r"SeasonEpisodeOrder\.nextConsecutiveAfter", "isCompleteSequenceSet", "isCompleteStalkerSeason",
            "AutoNextEpisodeGuard", r'optBoolean\("autoNextEpisode", false\)' 
        )
    ) and all("AutoNextEpisodeResolver.findNext" in (SRC / path).read_text(encoding="utf-8") for path in (
        "ui/PlayerActivity.kt", "ui/MobilePlayerActivity.kt", "ui/VlcFallbackActivity.kt", "ui/PlaybackKeepAliveService.kt"
    )),
}

# These were the broken 0.10.79/validator-only assumptions that produced the
# user's [7/12] failure. Reject their return rather than relaxing the new gate.
stale_assertions = {
    "Range must start exactly at the saved byte": r'bytes=\$previousBytes-',
    "If-Range must always be present": r'requestHeaders\["If-Range"\]\s*=\s*resumeValidator!!',
    "overlap range start must equal previousBytes": r'rangeStart\s*!=\s*previousBytes',
    "subtitle control must use the superseded label": r"Background transparency",
}
# Stage-7 must assert the implementation that is actually shipped. The former
# platform MediaSession constructor, a setter owned by the Activity, and the
# retired SeasonEpisodeOrder.isAfter helper caused repeat false failures.
service = (SRC / "ui/PlaybackKeepAliveService.kt").read_text(encoding="utf-8")
alignment_checks = {
    "PowerShell background notification guard matches the Media3 MediaLibrarySession implementation": all(
        token in preflight for token in (
            r"MediaLibrarySession\.Builder\(this, wrapped, libraryCallback\)",
            r"Notification\.MediaStyle\(\)",
            r"setMediaSession\(session\.platformToken\)",
            "ACTION_PLAY", "ACTION_PAUSE", "ACTION_STOP"
        )
    ) and r'MediaSession\(this, "AUREA Playback"\)' not in preflight
      and "class PlaybackKeepAliveService : MediaLibraryService()" in service,
    "PowerShell Android Auto guard checks the service visibility reader rather than the Activity setter": (
        "$service -notmatch 'isPlayerUiVisible'" in preflight and
        "$service -notmatch 'setPlayerUiVisible'" not in preflight and
        "if (!PlayerBackgroundRuntime.isPlayerUiVisible())" in service
    ),
    "PowerShell auto-next guard matches the season-first resolver method names": all(
        token in preflight for token in (
            r"SeasonEpisodeOrder\.nextAfter", r"SeasonEpisodeOrder\.nextConsecutiveAfter",
            "isCompleteSequenceSet", "isCompleteStalkerSeason"
        )
    ) and r"SeasonEpisodeOrder\.isAfter" not in preflight,
    "shared player action sheet uses the Minimal Dark panel token": (
        "const val PANEL_OVERLAY = 0xF511151A.toInt()" in (SRC / "ui/MobileUi.kt").read_text(encoding="utf-8")
        and "setColor(MobileUi.PANEL_OVERLAY)" in action_sheet
        and r"setColor\(MobileUi\.PANEL_OVERLAY\)" in preflight
        and "0xF5101B2E" not in preflight
    ),
    "Settings preflight matches the Minimal Dark prototype clean-list navigation": all(
        token in preflight for token in (
            "addCategoryRow", "Make it yours", "createCategoryPage\\(\"Connections\"",
            "createCategoryPage\\(\"Downloads & storage\"", "createCategoryPage\\(\"Library & artwork\"",
            "createCategoryPage\\(\"Subtitles\"", "createCategoryPage\\(\"Playback\"",
            "createCategoryPage\\(\"Security & privacy\""
        )
    ) and "categoryGridRow" not in preflight and "SETTINGS CATEGORIES" not in preflight,
}
checks.update(alignment_checks)

for label, passed in checks.items():
    print(("PASS" if passed else "FAIL") + ": " + label)
for label, pattern in stale_assertions.items():
    absent = re.search(pattern, preflight) is None
    print(("PASS" if absent else "FAIL") + ": stale assertion absent — " + label)

failed = [name for name, passed in checks.items() if not passed]
failed += ["stale assertion present — " + name for name, pattern in stale_assertions.items() if re.search(pattern, preflight)]
if failed:
    raise SystemExit("Phone preflight contract failed:\n- " + "\n- ".join(failed))
print(f"PASS: {len(checks) + len(stale_assertions)}/{len(checks) + len(stale_assertions)} phone preflight contract checks")

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$src = Join-Path $root 'app\src\main\java\com\techgorb\iptv\nativeapp'
function Read-App([string]$Relative) {
    $path = Join-Path $src $Relative
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { throw "Missing required source: $Relative" }
    return [System.IO.File]::ReadAllText($path, [System.Text.Encoding]::UTF8)
}
function Read-Project([string]$Relative) {
    $path = Join-Path $root $Relative
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { throw "Missing required project file: $Relative" }
    return [System.IO.File]::ReadAllText($path, [System.Text.Encoding]::UTF8)
}
function Normalize-Lines([string]$Value) { return $Value.Replace("`r`n", "`n").Replace("`r", "`n") }
function Has([string]$Text, [string]$Needle) { return (Normalize-Lines $Text).Contains((Normalize-Lines $Needle)) }
$checks = [System.Collections.Generic.List[object]]::new()
function Add-Check([string]$Name, [bool]$Ok) { $checks.Add([pscustomobject]@{ Name = $Name; Ok = $Ok }) }

$live = Read-App 'ui\MobileLiveActivity.kt'
$nav = Read-App 'ui\MobileNavigation.kt'
$player = Read-App 'ui\MobilePlayerActivity.kt'
$runtime = Read-App 'ui\PlayerBackgroundRuntime.kt'
$service = Read-App 'ui\PlaybackKeepAliveService.kt'
$settings = Read-App 'ui\MobileSettingsActivity.kt'
$downloads = Read-App 'ui\DownloadsActivity.kt'
$vodDetails = Read-App 'ui\MobileVodDetailsActivity.kt'
$tmdb = Read-App 'data\TmdbClient.kt'
$tmdbPolicy = Read-App 'data\TmdbMatchPolicy.kt'

# Live foreground preview hand-off and landscape/portrait interaction.
Add-Check 'Live full-screen action is implemented and uses the selected channel' ((Has $live 'private fun openFullScreenPlayer()') -and (Has $live 'val channel = selectedChannel') -and (Has $live 'Intent(this, MobilePlayerActivity::class.java)'))
Add-Check 'Live transfers its current preview session instead of starting a duplicate stream' ((Has $live 'PlayerBackgroundRuntime.keep(active, activeSource, channel, previewResolvedUrl, previewMimeType)') -and (Has $live 'handingOffToFullPlayer = true') -and (Has $live 'LIVE_PREVIEW_HANDED_TO_FULL_PLAYER'))
Add-Check 'Live Activity does not cancel/release the transferred preview while full player takes ownership' ((Has $live 'if (handingOffToFullPlayer && previewPlayer != null && PlayerBackgroundRuntime.player() === previewPlayer)') -and (Has $live 'val retainBackground = shouldRetainLivePreviewInBackground() ||'))
Add-Check 'Live screen reattaches a retained player or re-tunes after an ineligible foreground session is released' ((Has $live 'PlayerBackgroundRuntime.snapshot()?.takeIf') -and (Has $live 'Re-tune the selected channel rather than attaching a stale player'))
Add-Check 'Provider visibility controls remain separate from global source enablement' ((Has $live 'LiveBrowsePreferences.setVisibleSourceIds') -and (-not (Has $live 'SourceSelection.setEnabled')))
Add-Check 'Source categories stay grouped per provider with searchable channel rows and horizontal guide timeline' ((Has $live 'categoriesBySource[provider.id]') -and (Has $live 'Search channels in selected categories') -and (Has $live 'HorizontalScrollView(this)'))

# Floating mini-player while provider URL/media item is resolving.
Add-Check 'Floating mini-player is not hidden just because the retained player has no MediaItem yet' ((-not (Has $nav 'active.playbackState == Player.STATE_ENDED || active.currentMediaItem == null')) -and (Has $nav 'active.playbackState == Player.STATE_ENDED)'))
Add-Check 'Floating mini-player shows a connecting state and disables transport until media is ready' ((Has $nav 'MobileUi.text(activity, "CONNECTING"') -and (Has $nav 'miniStatus?.text = when (player.playbackState)') -and (Has $nav 'isEnabled = ready'))
Add-Check 'Floating mini-player follows MediaItem transition and playback-state callbacks' ((Has $nav 'onMediaItemTransition') -and (Has $nav 'onPlaybackStateChanged(playbackState: Int) = renderMiniPlayer()'))
Add-Check 'Single retained runtime still owns player, source, item and playback session metadata' ((Has $runtime 'data class Snapshot(') -and (Has $runtime 'fun keep(') -and (Has $runtime 'fun snapshot(): Snapshot?'))
Add-Check 'Foreground media service enforces per-source/category policy and reports whether a start request was accepted' ((Has $service 'BackgroundPlaybackPreferences.enabled(') -and (Has $service 'fun start(context: Context, player: Player): Boolean') -and (Has $service 'return true') -and (Has $service 'ContextCompat.startForegroundService'))
Add-Check 'Live and VOD callers store the actual foreground-service request result, not an assumed success' ((Has $live 'backgroundServiceStarted = PlaybackKeepAliveService.start(this, active)') -and (Has $player '.onSuccess { started ->') -and (Has $player 'backgroundServiceStarted = started'))

# VOD portrait information + TMDB repair.
Add-Check 'VOD player portrait panel supplements provider details with TMDB metadata' ((Has $player 'private fun renderPlayerTmdb(item: MediaEntry?, content: LinearLayout)') -and (Has $player 'TmdbClient.lookup(this@MobilePlayerActivity, item)'))
Add-Check 'TMDB player panel only updates when the async result still belongs to the current title' ((Has $player 'playingSource?.id != sourceId || playingEntry?.uid != itemUid') -and (Has $player 'vodTmdbSection !== section'))
Add-Check 'TMDB panel presents overview, rating, year, genres, cast and director when matched' ((Has $player 'addTmdbField("Overview", match.overview)') -and (Has $player 'addTmdbField("Genres", match.genres)') -and (Has $player 'match.cast') -and (Has $player 'match.director') -and (Has $player 'match.rating'))
Add-Check 'TMDB enable/API-key settings remain available to the user' ((Has $settings 'TmdbSettings.enabled(this@MobileSettingsActivity)') -and (Has $settings 'showTmdbKeyDialog()'))
Add-Check 'Title policy generates centred multi-word windows from the entire decorated provider title' ((Has $tmdbPolicy 'val idealStart = (tokens.size - size) / 2.0') -and (Has $tmdbPolicy 'windows.sortedWith(compareBy<Window>'))
Add-Check 'TMDB expands beyond the first eight title candidates when the first tranche lacks a strong title match' ((Has $tmdb 'titleQueries.take(8).forEach(::searchTitleVariant)') -and (Has $tmdb 'titleQueries.drop(8).take(16).forEach(::searchTitleVariant)') -and (Has $tmdb 'firstPassTitleSimilarity < 0.72'))
Add-Check 'TMDB final matching thresholds remain confidence-based after wider search' ((Has $tmdb 'val required = when') -and (Has $tmdb 'val hasEnoughTitleEvidence') -and (Has $tmdb 'val hasSeparation'))

# Preserve current feature integrations.
Add-Check 'OpenSubtitles retains enabled/API key/optional account settings and secure key handling' ((Has $settings 'OpenSubtitlesClient.enabled(this@MobileSettingsActivity)') -and (Has $settings 'OpenSubtitles API key') -and (Has $settings 'saveAccountCredentials') -and (Has $settings 'testLogin'))
Add-Check 'OpenSubtitles search/download remains inside the compact shared player sheet' ((Has $player 'PlayerPanelChoice("OpenSubtitles", "Search online subtitles")') -and (Has $player 'showSubtitleSearchPanel()') -and (Has $player 'showSharedPlayerSheet("OpenSubtitles", "Search and download subtitles")') -and (Has $player 'OpenSubtitlesClient.download'))
Add-Check 'Audio and subtitle controls continue to use the compact PlayerActionSheet, not full-screen panels' ((Has $player 'private fun showPlayerChoicePanel') -and (Has $player 'playerActionSheet.addItems') -and (Has $player 'onAudio = { showTrackChoices') -and (Has $player 'onSubtitles = { showSubtitleMenu'))
Add-Check 'Subtitle appearance and sync options remain in the current player controls flow' ((Has $player 'showSubtitlePlayerSettings()') -and (Has $player 'SubtitleAppearanceSettings') -and (Has $player 'adjustSubtitleOffset'))
Add-Check 'VOD download and offline playback remain integrated from the VOD details screen' ((Has $vodDetails 'OfflineDownloadManager.enqueue') -and (Has $vodDetails 'OfflineContentStore.find'))
Add-Check 'Downloads continue displaying measured speed and estimated time remaining' ((Has $downloads 'formatSpeed(values.speedBytesPerSecond)') -and (Has $downloads 'formatDuration(values.etaSeconds)') -and (Has $downloads 'remaining'))
Add-Check 'Download UI remains connected to live WorkManager progress updates' ((Has $downloads 'OfflineDownloadWorker.KEY_SPEED_BYTES_PER_SECOND') -and (Has $downloads 'OfflineDownloadWorker.KEY_ETA_SECONDS') -and (Has $downloads 'refreshProgressViews()'))

# Release and build-gate wiring.
$version = Read-Project 'app\build.gradle.kts'
Add-Check 'R4.12 retains app version 0.10.86 and versionCode 181' ((Has $version 'versionName = "0.10.86"') -and (Has $version 'versionCode = 181'))
$builder = Read-Project 'BUILD-IPTV-PLAYER-WINDOWS.bat'
$stage7 = $builder.IndexOf('[7/12]', [System.StringComparison]::Ordinal)
$r412 = $builder.IndexOf('check-0.10.80-r4.12-feature-preservation.ps1', [System.StringComparison]::Ordinal)
$stage8 = $builder.IndexOf('[8/12]', [System.StringComparison]::Ordinal)
Add-Check 'Windows stage [7/12] runs R4.12 integration regression before Android build stage' ($stage7 -ge 0 -and $r412 -gt $stage7 -and $stage8 -gt $r412)
$workflow = Read-Project '.github\workflows\android-phone-build.yml'
Add-Check 'GitHub Actions executes the same R4.12 integration regression contract' (Has $workflow 'python3 tests/check-0.10.80-r4.12-feature-preservation.py')

$failed = @($checks | Where-Object { -not $_.Ok })
foreach ($item in $checks) {
    if ($item.Ok) { Write-Host "PASS: $($item.Name)" -ForegroundColor Green }
    else { Write-Host "FAIL: $($item.Name)" -ForegroundColor Red }
}
Write-Host "R4.12 player, background, TMDB and preserved-feature contract: $($checks.Count - $failed.Count)/$($checks.Count) passed"
if ($failed.Count -gt 0) { exit 1 }
exit 0

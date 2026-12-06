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
$prefs = Read-App 'data\LiveBrowsePreferences.kt'
$player = Read-App 'ui\MobilePlayerActivity.kt'
$vodDetails = Read-App 'ui\MobileVodDetailsActivity.kt'

# Live entry and source/category browsing.
Add-Check 'Live navigation no longer opens a source chooser when multiple providers are enabled' ((-not (Has $nav '"Choose Live TV source"')) -and (Has $nav 'Intent(activity, MobileLiveActivity::class.java)'))
Add-Check 'Live Activity receives the complete enabled source collection' (Has $live 'availableSources = SourceSelection.enabled(this, db.sources())')
Add-Check 'Live visibility is persisted independently in its own preference namespace' ((Has $prefs 'private const val PREFS = "native_tv_live_browse"') -and (-not (Has $prefs 'SourceSelection.isEnabled')) -and (Has $prefs 'setVisibleSourceIds'))
Add-Check 'Source visibility and category filters are keyed independently per provider' ((Has $prefs '"visible_source_ids"') -and (Has $prefs '"selected_categories_"') -and (Has $prefs 'selectedCategoryIds(context: Context, sourceId: Long)'))
Add-Check 'Category menu has All sources plus provider-specific source checkboxes and source-grouped categories' ((Has $live 'text = "All sources"') -and (Has $live 'sourceChecks[provider.id]') -and (Has $live 'categoriesBySource[provider.id]') -and (Has $live 'text = "All categories"'))
Add-Check 'A user can combine sources without changing the global enabled-source settings' ((Has $live 'workingSources.addAll(enabledIds)') -and (Has $live 'LiveBrowsePreferences.setVisibleSourceIds') -and (-not (Has $live 'SourceSelection.setEnabled')))
Add-Check 'Provider categories remain filtered per source rather than merged into one category ID set' ((Has $live 'LiveBrowsePreferences.selectedCategoryIds(this@MobileLiveActivity, provider.id)') -and (Has $live 'db.media(provider.id, Kind.LIVE'))
$filterPane = $live.IndexOf('pane.addView(filterRow', [System.StringComparison]::Ordinal)
$categoryPane = $live.IndexOf('pane.addView(categoryButton', [System.StringComparison]::Ordinal)
$filterRoot = $live.IndexOf('root.addView(filterRow', [System.StringComparison]::Ordinal)
$categoryRoot = $live.IndexOf('root.addView(categoryButton', [System.StringComparison]::Ordinal)
Add-Check 'Channel search is positioned before the category dropdown in portrait and landscape drawer' ((Has $live 'filterRow = LinearLayout') -and $filterPane -ge 0 -and $categoryPane -gt $filterPane -and $filterRoot -ge 0 -and $categoryRoot -gt $filterRoot)
Add-Check 'Channel rows show their owning provider to disambiguate same-named channels' ((Has $live 'val providerName = availableSources.firstOrNull { it.id == item.sourceId }?.name') -and (Has $live ('holder.meta.text = "$providerName ' + [char]0x00B7)))
Add-Check 'Selected Live channel expands its own guide rail, with horizontal programme scrolling' ((Has $live 'holder.guide.visibility = if (selected) View.VISIBLE else View.GONE') -and (Has $live 'val scroll = HorizontalScrollView(this)') -and (Has $live 'adapter.setSelected(channel.sourceId, channel.uid, programmes)'))
Add-Check 'Landscape Live uses full-screen video and a translucent left channel pane with a toggle' ((Has $live 'landscapeRoot.addView(preview, FrameLayout.LayoutParams(-1, -1))') -and (Has $live '0xE611151A.toInt()') -and (Has $live 'toggleChannelPane()'))
Add-Check 'Landscape Live hides system bars and portrait Live keeps the compact preview layout' ((Has $live 'setLiveSystemBars(fullscreen = true)') -and (Has $live 'setLiveSystemBars(fullscreen = false)') -and (Has $live 'MobileUi.dp(this, 196)'))
Add-Check 'Recent Live history remains available in the category selector' ((Has $live 'text = "Recently played"') -and (Has $live 'currentCategory = if (checked) "__recent__" else null'))

# Background Live ownership and start timing.
$serviceStart = $live.IndexOf('PlaybackKeepAliveService.start(this, active)', [System.StringComparison]::Ordinal)
$urlResolve = $live.IndexOf('val url = withContext(Dispatchers.IO)', [System.StringComparison]::Ordinal)
Add-Check 'Live background service is requested before provider URL resolution' ($serviceStart -ge 0 -and $urlResolve -gt $serviceStart)
Add-Check 'Live tune resolver uses an Activity-independent scope so it can finish while covered' ((Has $live 'CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)') -and (Has $live 'previewJob = previewScope.launch'))
Add-Check 'onStop retains eligible Live player ownership instead of unconditionally releasing it' ((Has $live 'private fun shouldRetainLivePreviewInBackground()') -and (Has $live 'if (shouldRetainLivePreviewInBackground())') -and (Has $live 'LIVE_PREVIEW_TRANSFERRED_TO_BACKGROUND'))
Add-Check 'Ineligible Live categories still stop or release their preview player' (Has $live "else {`n            previewToken++`n            previewJob?.cancel()`n            releasePreviewPlayer()")
Add-Check 'Live background runtime is updated with the resolved URL only when background playback is allowed' ((Has $live 'if ((backgroundAllowed && backgroundServiceStarted) || handingOffToFullPlayer) {') -and (Has $live 'PlayerBackgroundRuntime.keep(active, activeSource, channel, url'))
Add-Check 'Live reattachment compares both source ID and channel UID' ((Has $live 'snapshot.source.id == selectedChannel?.sourceId') -and (Has $live 'snapshot.item.uid == selectedChannel?.uid'))
Add-Check 'Multi-source channel selection and favourites are scoped by source ID plus UID' ((Has $live 'favoritesBySource') -and (Has $live 'selectedSourceId') -and (Has $live 'it.sourceId == sourceId && it.uid == uid'))

# YouTube-style portrait VOD and rotation behavior.
Add-Check 'Portrait VOD information panel scrolls below the 16:9 video surface' ((Has $player 'android.widget.ScrollView(this@MobilePlayerActivity)') -and (Has $player 'params.topMargin = if (compact) videoHeight else 0') -and (Has $player 'val videoHeight = if (compact) (width * 9f / 16f)'))
Add-Check 'VOD description, metadata, genre, cast and director populate the lower information panel' ((Has $player 'private fun renderVodInfo(item: MediaEntry?)') -and (Has $player 'VodMetadata.parse(it.stalkerMeta)') -and (Has $player '"Description"') -and (Has $player 'metadata.genres') -and (Has $player 'metadata.cast') -and (Has $player 'metadata.director'))
Add-Check 'Portrait compact layout is VOD-only and landscape returns to fullscreen' ((Has $player '!isLivePlayback && !fullscreenOverride') -and (Has $player 'ORIENTATION_PORTRAIT || windowedOverride') -and (Has $player 'playerChrome.setFullscreen(!compact)'))
Add-Check 'Player exposes rotation lock and unlock restores sensor orientation for VOD' ((Has $player 'onToggleRotationLock = { toggleRotationLock() }') -and (Has $player 'ActivityInfo.SCREEN_ORIENTATION_LOCKED') -and (Has $player 'else ActivityInfo.SCREEN_ORIENTATION_SENSOR'))
Add-Check 'VOD details page shares provider metadata and launches the native player' ((Has $vodDetails 'VodMetadata.parse(item.stalkerMeta)') -and (Has $vodDetails 'putExtra("kind", item.kind.name)'))

$version = Read-Project 'app\build.gradle.kts'
Add-Check 'R4.11 increments Android versionCode without changing the app version name' ((Has $version 'versionName = "0.10.86"') -and (Has $version 'versionCode = 181'))
$builder = Read-Project 'BUILD-IPTV-PLAYER-WINDOWS.bat'
$stage7 = $builder.IndexOf('[7/12]', [System.StringComparison]::Ordinal)
$r411 = $builder.IndexOf('check-0.10.80-r4.11-live-vod-ux.ps1', [System.StringComparison]::Ordinal)
$stage8 = $builder.IndexOf('[8/12]', [System.StringComparison]::Ordinal)
Add-Check 'Windows stage [7/12] executes the new R4.11 regression contract' ($stage7 -ge 0 -and $r411 -gt $stage7 -and $stage8 -gt $r411)
$workflow = Read-Project '.github\workflows\android-phone-build.yml'
Add-Check 'GitHub Actions executes the same R4.11 regression contract' (Has $workflow 'python3 tests/check-0.10.80-r4.11-live-vod-ux.py')

$failed = @($checks | Where-Object { -not $_.Ok })
foreach ($item in $checks) {
    if ($item.Ok) { Write-Host "PASS: $($item.Name)" -ForegroundColor Green }
    else { Write-Host "FAIL: $($item.Name)" -ForegroundColor Red }
}
Write-Host "R4.11 Live/VOD UX and background playback contract: $($checks.Count - $failed.Count)/$($checks.Count) passed"
if ($failed.Count -gt 0) { exit 1 }
exit 0

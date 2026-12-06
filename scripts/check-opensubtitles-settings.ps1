$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$src = Join-Path $root 'app\src\main\java\com\techgorb\iptv\nativeapp'
$client = Get-Content -LiteralPath (Join-Path $src 'data\OpenSubtitlesClient.kt') -Raw
$player = Get-Content -LiteralPath (Join-Path $src 'ui\MobilePlayerActivity.kt') -Raw
$vlc = Get-Content -LiteralPath (Join-Path $src 'ui\VlcFallbackActivity.kt') -Raw
$playerSheet = Get-Content -LiteralPath (Join-Path $src 'ui\PlayerActionSheet.kt') -Raw
$settings = Get-Content -LiteralPath (Join-Path $src 'ui\MobileSettingsActivity.kt') -Raw
$manifest = Get-Content -LiteralPath (Join-Path $root 'app\src\main\AndroidManifest.xml') -Raw
$gradle = Get-Content -LiteralPath (Join-Path $root 'app\build.gradle.kts') -Raw
$problems = [System.Collections.Generic.List[string]]::new()
$clientSaveBlock = [regex]::Match($client, '(?s)fun saveAndEnableApiKey\(context: Context, value: String\): Boolean\s*=\s*runCatching\s*\{.*?(?=\n    fun apiKey\()')
$playerKeyBlock = [regex]::Match($player, '(?s)private fun showSubtitleApiKeyPanel\(\).*?(?=\n    private fun )')
$vlcKeyBlock = [regex]::Match($vlc, '(?s)private fun showSubtitleApiKeyPanel\(\).*?(?=\n    private fun )')
if ($client -notmatch 'fun saveApiKey\(context: Context, value: String\): Boolean' -or $client -notmatch 'CredentialVault\.encrypt\(normalized\)' -or $client -notmatch '\.commit\(\)' -or $client -notmatch 'apiKey\(context\) == normalized' -or -not $clientSaveBlock.Success -or $clientSaveBlock.Value -notmatch 'saveApiKey\(context, normalized\)' -or $clientSaveBlock.Value -notmatch 'setEnabled\(context, true\)' -or $clientSaveBlock.Value -notmatch 'apiKey\(context\) == normalized') { $problems.Add('OpenSubtitles API key must be encrypted, committed and read back successfully before enabling.') }
if ($client -notmatch 'fun setEnabled\(context: Context, enabled: Boolean\): Boolean' -or $client -notmatch 'if \(enabled && !hasApiKey\(context\)\) return false') { $problems.Add('OpenSubtitles must not be enabled unless a decryptable API key exists.') }
if (-not $playerKeyBlock.Success -or $playerKeyBlock.Value -notmatch 'IME_FLAG_NO_EXTRACT_UI' -or $playerKeyBlock.Value -notmatch 'IME_FLAG_NO_FULLSCREEN' -or $playerKeyBlock.Value -notmatch 'IME_ACTION_DONE' -or $playerKeyBlock.Value -notmatch '(?s)setOnEditorActionListener\s*\{.*?IME_ACTION_DONE.*?saveKey\(\)' -or $playerKeyBlock.Value -notmatch 'showSoftInput\(keyInput' -or $player -notmatch 'WindowInsetsCompat\.Type\.ime\(\)' -or $player -notmatch 'ViewCompat\.setOnApplyWindowInsetsListener') { $problems.Add('Player API-key input must use compact IME mode, Done-to-save and keyboard focus.') }
if ($player -notmatch '(?s)withContext\(Dispatchers\.IO\)\s*\{\s*OpenSubtitlesClient\.saveAndEnableApiKey\(this@MobilePlayerActivity, key\)') { $problems.Add('Player must persist and verify the key inside Dispatchers.IO.') }
if ($settings -notmatch 'SUBTITLE PROVIDER' -or $settings -notmatch 'Enable OpenSubtitles' -or $settings -notmatch 'OpenSubtitles API key' -or $settings -notmatch 'Save API key' -or $settings -notmatch 'Remove') { $problems.Add('Mobile Settings must expose OpenSubtitles enable, key save and remove controls.') }
if ($settings -notmatch 'OpenSubtitlesClient\.saveAndEnableApiKey' -or $settings -notmatch 'Dispatchers\.IO' -or $settings -notmatch 'IME_FLAG_NO_EXTRACT_UI' -or $settings -notmatch 'IME_FLAG_NO_FULLSCREEN') { $problems.Add('Settings must save the encrypted key on IO and keep the API field in compact IME mode.') }
if ($playerSheet -notmatch 'fun updateImeInset\(bottomInsetPx: Int\)' -or $playerSheet -notmatch 'Gravity.END or Gravity.BOTTOM' -or $playerSheet -notmatch 'params.bottomMargin = bottomInsetPx' -or $player -notmatch '(?s)private fun showSharedPlayerSheet.*?installPlayerSheetImeInsets\(\)' -or $player -notmatch 'playerActionSheet.updateImeInset' -or $vlc -notmatch '(?s)private fun showPlayerSheet.*?installPlayerSheetImeInsets\(\)' -or $vlc -notmatch 'playerActionSheet.updateImeInset') { $problems.Add('The shared themed player sheet must resize and move above the keyboard on both playback backends.') }
if (-not $vlcKeyBlock.Success -or $vlcKeyBlock.Value -notmatch 'IME_FLAG_NO_EXTRACT_UI' -or $vlcKeyBlock.Value -notmatch 'IME_FLAG_NO_FULLSCREEN' -or $vlcKeyBlock.Value -notmatch 'IME_ACTION_DONE' -or $vlcKeyBlock.Value -notmatch '(?s)setOnEditorActionListener\s*\{.*?IME_ACTION_DONE.*?saveKey\(\)' -or $vlcKeyBlock.Value -notmatch 'showSoftInput\(keyInput' -or $vlc -notmatch 'WindowInsetsCompat\.Type\.ime\(\)' -or $vlc -notmatch 'ViewCompat\.setOnApplyWindowInsetsListener' -or $vlc -notmatch '(?s)withContext\(Dispatchers\.IO\)\s*\{\s*OpenSubtitlesClient\.saveAndEnableApiKey\(this@VlcFallbackActivity, key\)' -or $manifest -notmatch 'android:name="\.ui\.VlcFallbackActivity"[^>]*android:windowSoftInputMode="adjustResize"') { $problems.Add('VLC player must use the same compact, keyboard-aware and securely saved OpenSubtitles key panel.') }
if ($manifest -notmatch 'android:name="\.ui\.MobilePlayerActivity"[^>]*android:windowSoftInputMode="adjustResize"') { $problems.Add('Mobile player must resize around the keyboard for its compact API-key editor.') }
$vlcDownloadBlock = [regex]::Match($vlc, '(?s)private fun showSubtitleSearchPanel\(\).*?private fun activateDownloadedSubtitle\(')
$vlcSubtitleMenu = [regex]::Match($vlc, '(?s)private fun showSubtitleTracks\(.*?private fun showPlaybackSpeeds\(')
$vlcActivateBlock = [regex]::Match($vlc, '(?s)private fun activateDownloadedSubtitle\(.*?private fun removeSavedSubtitle\(')
$vlcMediaBlock = [regex]::Match($vlc, '(?s)private fun createVlcMedia\(.*?/\*\* A shorter but still conservative VOD cache')
if (-not $vlcDownloadBlock.Success -or
    $vlcDownloadBlock.Value -notmatch 'OpenSubtitlesClient\.download\(' -or
    $vlcDownloadBlock.Value -notmatch 'SubtitleMemory\.save\(' -or
    $vlcDownloadBlock.Value -notmatch 'activateDownloadedSubtitle\(downloadedFile\)' -or
    $vlcDownloadBlock.Value -match 'SubtitleFileImporter\.importBytes\(' -or
    $vlcDownloadBlock.Value -match '\.delete\(\)') {
    $problems.Add('VLC OpenSubtitles download must retain the single app-private file returned by OpenSubtitlesClient; a second deterministic import followed by deletion removes the subtitle from its saved identity.')
}
if (-not $vlcSubtitleMenu.Success -or
    $vlcSubtitleMenu.Value -notmatch 'SubtitleMemory\.get\(this, sourceId, itemUid\)' -or
    $vlcSubtitleMenu.Value -notmatch 'Downloaded.{0,4}\$\{saved\.language' -or
    $vlcSubtitleMenu.Value -notmatch 'activateDownloadedSubtitle\(saved\.file\)') {
    $problems.Add('VLC subtitle menu must show and activate the saved OpenSubtitles file for the current source/title.')
}
if (-not $vlcActivateBlock.Success -or
    $vlcActivateBlock.Value -notmatch 'intent\.putExtra\(EXTRA_SUBTITLE_PATH, file\.absolutePath\)' -or
    $vlcActivateBlock.Value -notmatch 'createVlcMedia\(vlc, url\)' -or
    $vlcActivateBlock.Value -notmatch 'startPositionMs = position') {
    $problems.Add('VLC downloaded subtitle activation must set the persistent subtitle path and preserve playback position.')
}
if (-not $vlcMediaBlock.Success -or
    $vlcMediaBlock.Value -notmatch 'if \(file\.isFile\) media\.addOption\(":sub-file=\$\{file\.absolutePath\}"\)') {
    $problems.Add('VLC media creation must attach the existing downloaded subtitle file to the active media.')
}
$mobileDownloadBlock = [regex]::Match($player, '(?s)val savedFile = OpenSubtitlesClient\.download\(.*?closeSubtitleSearchPanel\(\)')
if (-not $mobileDownloadBlock.Success -or
    $mobileDownloadBlock.Value -notmatch 'SubtitleMemory\.save\(this@MobilePlayerActivity' -or
    $mobileDownloadBlock.Value -notmatch 'enableDownloadedSubtitle\(downloaded\.first\)') {
    $problems.Add('Media3 OpenSubtitles download must save the managed file and activate its downloaded subtitle overlay.')
}
$searchBlock = [regex]::Match($player, '(?s)private fun showSubtitleSearchPanel\(\).*?private fun closeSubtitleSearchPanel\(\)')
$vlcSearchBlock = [regex]::Match($vlc, '(?s)private fun showSubtitleSearchPanel\(\).*?private fun activateDownloadedSubtitle\(')
if (-not $searchBlock.Success -or ([regex]::Matches($searchBlock.Value, 'panel\.addView\(searchButton')).Count -ne 1 -or -not $vlcSearchBlock.Success -or ([regex]::Matches($vlcSearchBlock.Value, 'body\.addView\(searchButton')).Count -ne 1) { $problems.Add('Subtitle search button must be attached exactly once in both backends to avoid a duplicate-parent runtime exception.') }
if ($gradle -notmatch 'versionCode\s*=\s*181' -or $gradle -notmatch 'versionName\s*=\s*"0\.10\.86"') { $problems.Add('OpenSubtitles correction package must be version 0.10.86 / code 181.') }
if ($problems.Count) { Write-Host 'OPENSUBTITLES REGRESSION PREFLIGHT FAILED:' -ForegroundColor Red; $problems | ForEach-Object { Write-Host " - $_" -ForegroundColor Red }; exit 1 }
Write-Host 'PASS: OpenSubtitles secure key flow, downloaded subtitle persistence, menu discovery, VLC media attachment, Media3 overlay and compact keyboard regression.' -ForegroundColor Green

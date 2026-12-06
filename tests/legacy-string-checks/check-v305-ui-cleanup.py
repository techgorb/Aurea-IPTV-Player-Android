from pathlib import Path
import xml.etree.ElementTree as ET
r=Path(__file__).resolve().parents[1]
src=r/'app/src/main'
ui=src/'java/com/techgorb/iptv/nativeapp/ui'
for f in (src/'res').rglob('*.xml'): ET.parse(f)
for removed in ('tv_focus_row.xml','tv_focus_plain.xml'):
    assert not (src/'res/drawable'/removed).exists()
    assert not any(removed.removesuffix('.xml') in f.read_text() for f in ui.glob('*.kt'))
shared=(ui/'TvUi.kt').read_text()
assert 'R.drawable.tv_focus_list' in shared
assert 'R.drawable.tv_focus' in shared
style=(ui/'AureaStyle.kt').read_text()
assert 'if(elevated)62 else 0' in style
search=(ui/'SearchResultsAdapter.kt').read_text()
assert 'name.setTextColor(if(focused)TvUi.focusInk else TvUi.white)' in search
browser=(ui/'BrowserActivity.kt').read_text()
assert 'if(cinematicVOD)93 else 62' in browser
assert 'if(cinematicVOD)58 else 38' in browser
assert 'onNavigateToMenu' in (ui/'VodRailsAdapter.kt').read_text()
home=(ui/'HomeActivity.kt').read_text()
assert 'restoreHomeFocus()' in home and '"Sources","Manage IPTV connections"' in home
series=(ui/'SeriesEpisodesActivity.kt').read_text()
assert 'loadingPaged' in series and 'displayedRows' in series and 'it!="0"' in series
source=(ui/'SourceActivity.kt').read_text()
assert 'scan.setBackgroundResource' in source and 'MacAddress.normalize' in source
player=(ui/'PlayerActivity.kt').read_text()
assert 'installPlayerControls(' in player and 'ExoPlayer.Builder' in player
settings=(ui/'SettingsActivity.kt').read_text()
assert 'Manage locked and hidden categories' in settings
assert 'Library & Sources' in settings
config=(r/'app/build.gradle.kts').read_text()
assert 'versionCode = 59' in config and '3.0.5-ui-cleanup-rc1' in config
print('PASS: v3.0.5 UI focus, visual dedupe, navigational guard, source/player and version structural checks')

"""Source-level invariants only: NOT a Gradle compilation/device rendering test."""
from pathlib import Path
import re
from xml.etree import ElementTree as ET
root=Path(__file__).resolve().parents[1]
ui=root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui'
t=lambda f:(ui/f).read_text()
checks={
 'cached library artwork in Home hero': 'heroArt.load(entry.artwork) {size(800,450);crossfade(false)}' in t('HomeActivity.kt'),
 'Home features real category art': 'moviesShortcutArt?.apply' in t('HomeActivity.kt') and 'seriesShortcutArt?.apply' in t('HomeActivity.kt'),
 'Home first poster Left opens navigation': 'if(delta<0 && index==0)focusHomeMenu()' in t('HomeActivity.kt'),
 'Home menu Right restores prior poster': 'restoreHomeFocus()' in t('HomeActivity.kt'),
 'Source offers three protocols': 'SourceType.STALKER,SourceType.XTREAM,SourceType.M3U' in t('SourceActivity.kt'),
 'Source form uses source-specific help': 'helpContent.text=when(value)' in t('SourceActivity.kt'),
 'Scan dashboard shows genuine stages': 'showScanDashboard()' in t('SourceActivity.kt') and 'isIndeterminate=true' in t('SourceActivity.kt'),
 'Scan count tiles read indexed/provider counts': 'AureaStyle.countTile(this,title,value)' in t('SourceActivity.kt') and 'categoryTotalSummary' in t('SourceActivity.kt'),
 'VOD uses fixed poster canvas': 'fixVodCanvasWidth()' in t('BrowserActivity.kt'),
 'Live preview has Media3 view': 'previewView=PlayerView(this)' in t('BrowserActivity.kt'),
 'EPG remains from actual data': 'epgRepository' in t('BrowserActivity.kt'),
 'Large-series virtual slots untouched': 'announcedTotal' in t('SeriesEpisodesActivity.kt') and 'replaceAt(' in t('SeriesEpisodesActivity.kt'),
 'Series art lazy and bounded': 'load(backdrop) {size(880,260);crossfade(false)}' in t('SeriesEpisodesActivity.kt'),
 'Detail uses provider metadata': 'VodMetadata.parse(item.stalkerMeta)' in t('VodDetailsActivity.kt'),
 'Player remains Media3': 'ExoPlayer.Builder(this).build()' in t('PlayerActivity.kt'),
 'Player right-side drawer': 'showSidePanel(' in t('PlayerActivity.kt'),
 'Settings five sections': all(x in t('SettingsActivity.kt') for x in ['Library & Sources','Playback & Guide','Appearance','Parental Controls','Advanced & Data']),
 'Category lock managed through PIN': 'configureLockedCategories()' in t('SettingsActivity.kt'),
 'Source manager retains refresh': 'SourceRefreshWorker' in t('SourceManagerActivity.kt'),
 'No embedded WebView': not any('WebView' in f.read_text() for f in ui.glob('*.kt')),
 'Previously reported color typo absent': 'android.R.color.TRANSPARENT' not in t('TvUi.kt'),
 'Compatible v3.1+ version': bool(re.search(r'versionCode\s*=\s*(?:6[0-9]|[7-9][0-9]|[1-9][0-9]{2,})\b', (root/'app/build.gradle.kts').read_text())),
}
for name,ok in checks.items():
 if not ok:raise SystemExit(f'FAIL: {name}')
for f in (root/'app/src/main/res').rglob('*.xml'):ET.parse(f)
print(f'PASS: {len(checks)} screen, focus, source, player and theme static contracts; XML parse')

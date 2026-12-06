from pathlib import Path
import re,sqlite3,xml.etree.ElementTree as ET,zipfile
root=Path(__file__).resolve().parents[1]
src=root/'app/src/main/java/com/techgorb/iptv/nativeapp'
read=lambda p:(src/p).read_text()
browse=read('ui/BrowserActivity.kt');player=read('ui/PlayerActivity.kt')
detail=read('ui/VodDetailsActivity.kt');episodes=read('ui/SeriesEpisodesActivity.kt')
epg=read('ui/EpgGuideActivity.kt');db=read('data/TvDatabase.kt')
manifest=ET.parse(root/'app/src/main/AndroidManifest.xml')
ns='{http://schemas.android.com/apk/res/android}'
for name in ('.ui.VodDetailsActivity','.ui.EpgGuideActivity'):
    assert manifest.find(f'.//activity[@{ns}name="{name}"]') is not None,name
assert 'categoryFocusJob=lifecycleScope.launch' in browse
assert 'previewCategory(cat)' in browse and 'setNavigationState(menu=false,categoriesOpen=true)' in browse
assert 'ParentalControls.needsUnlock' in browse
assert 'showDetails(item)' in browse and 'openFullGuide()' in browse
assert 'VodMetadata.parse(item.stalkerMeta)' in detail
assert 'load(item.artwork) {size(320,480);crossfade(false)}' in detail
assert 'EpisodeDisplayNames.format(series?.name.orEmpty(),item.name,item.subtitle)' in episodes
assert 'SeasonDisplayNames.format(series?.name.orEmpty(),it.title,it.number)' in episodes
assert 'subtitlePicker.launch' in player and 'ActivityResultContracts.OpenDocument()' in player
assert 'attachSubtitle(uri)' in player and 'setSubtitleConfigurations(listOf(config))' in player
assert 'parent.addView(controls,FrameLayout.LayoutParams(-1,TvUi.dp(this,105),Gravity.BOTTOM))' in player
assert 'showPlayerSettings()' in player and 'showSubtitleMenu()' in player
assert 'pageSize=8' in epg and 'Semaphore(3)' in epg and 'repository.schedule(src,channel)' in epg
assert 'oldVersion < 14' in db and 'idx_media_search_prefix' in db and 'prefixOnly:Boolean=false' in db
assert 'Kind.values().flatMap {db.media(src.id,it,search=term,limit=70,prefixOnly=true)}' in browse
assert 'versionCode = 34' in (root/'app/build.gradle.kts').read_text()
wrapper=root/'gradle/wrapper/gradle-wrapper.jar'
assert wrapper.exists() and wrapper.stat().st_size>30_000
with zipfile.ZipFile(wrapper) as z:
    assert any(name.endswith('GradleWrapperMain.class') for name in z.namelist())
# Verify index DDL on a real local SQLite engine, not a mocked result.
ddl=re.search(r'CREATE INDEX idx_media_search_prefix ON media\(([^\"]+)\)',db).group(1)
assert 'name COLLATE NOCASE' in ddl
conn=sqlite3.connect(':memory:')
conn.execute('CREATE TABLE media(source_id INTEGER,kind TEXT,name TEXT)')
conn.execute(f'CREATE INDEX idx_media_search_prefix ON media({ddl})')
for n in ['Dexter','Dexter New Blood','Better Call Saul','Breaking Bad']:
    conn.execute('INSERT INTO media VALUES(1,\'SERIES\',?)',(n,))
plan=' '.join(str(v) for row in conn.execute("EXPLAIN QUERY PLAN SELECT name FROM media WHERE source_id=1 AND kind='SERIES' AND name LIKE 'Dex%' ORDER BY name COLLATE NOCASE") for v in row)
assert 'idx_media_search_prefix' in plan,plan
print('PASS v2.9.2: category focus, movie details, seasons, subtitles, guide, compact player, search index, Gradle wrapper')

#!/usr/bin/env python3
"""Source integration + v10->v11 migration verification. Android compilation not implied."""
from pathlib import Path
import re,sqlite3
r=Path(__file__).resolve().parents[1]
src=r/'app/src/main/java/com/techgorb/iptv/nativeapp'
repo=(src/'data/CatalogRepository.kt').read_text()
p=(src/'provider/StalkerProvider.kt').read_text()
db=(src/'data/TvDatabase.kt').read_text()
b=(src/'ui/BrowserActivity.kt').read_text()
rail=(src/'ui/VodRailsAdapter.kt').read_text()
settings=(src/'ui/SettingsActivity.kt').read_text()
assert 'seedStalkerDirectory(source,p)' in repo
assert 'registerObservedVod(source,result.observed)' in repo
assert 'sampleStalkerCategoryBatch' in repo
assert 'quickAllSample' in p and 'val observed: List<MediaEntry> = entries' in p
assert 'val seriesCategories=group.categories.map' not in repo
assert 'providerTotal:Int' in repo or 'providerTotal: Int' in repo
assert 'startCategorySampling()' in b
assert 'categorySampleJob?.cancel()' in b
assert 'item.uid' in b or 'it.uid' in b
assert 'notifyItemRangeInserted(oldSize,incoming.size-oldSize)' in rail
assert 'Indexed movies=' in settings and 'not library totals' in settings
assert any(f'"iptv_native.db", null, {v}' in db for v in (14,15))
assert 'vod_category_checks' in db and 'markVodRouteChecked' in db
assert (r/'gradle/wrapper/gradle-wrapper.jar').stat().st_size>30000
version=int(re.search(r'versionCode\s*=\s*(\d+)',(r/'app/build.gradle.kts').read_text()).group(1))
assert version>=31
# Execute the actual statements in the v11 branch against a minimal v10 SQLite schema.
branch=db.split('if (oldVersion < 11) {',1)[1].split('\n        }',1)[0]
commands=re.findall(r'db\.execSQL\("([^"]+)"\)',branch)
assert len(commands)==5,commands
conn=sqlite3.connect(':memory:'); c=conn.cursor()
c.executescript('''
CREATE TABLE sources(id INTEGER PRIMARY KEY,type TEXT); INSERT INTO sources VALUES(1,'STALKER'),(2,'XTREAM');
CREATE TABLE media(source_id INTEGER,kind TEXT,id TEXT); INSERT INTO media VALUES(1,'LIVE','channel'),(1,'MOVIE','film'),(2,'MOVIE','other');
CREATE TABLE favorites(source_id INTEGER,id TEXT,kind TEXT); INSERT INTO favorites VALUES(1,'film','MOVIE');
CREATE TABLE vod_categories(source_id INTEGER,kind TEXT,id TEXT,name TEXT); INSERT INTO vod_categories VALUES(1,'MOVIE','vod::5','X'),(1,'SERIES','vod::5','X'),(2,'MOVIE','10','Y');
CREATE TABLE vod_page_progress(source_id INTEGER,kind TEXT,category_id TEXT); INSERT INTO vod_page_progress VALUES(1,'MOVIE','vod::5'),(2,'MOVIE','10');
CREATE TABLE vod_category_totals(source_id INTEGER,module TEXT,category_id TEXT,total INTEGER); INSERT INTO vod_category_totals VALUES(1,'vod','0',103286),(2,'movie','0',20);
''')
for sql in commands:c.execute(sql.replace('$stalker',"SELECT id FROM sources WHERE type='STALKER'"))
assert c.execute('SELECT COUNT(*) FROM vod_categories WHERE source_id=1').fetchone()[0]==0
assert c.execute('SELECT COUNT(*) FROM vod_categories WHERE source_id=2').fetchone()[0]==1
assert c.execute('SELECT COUNT(*) FROM media WHERE source_id=1').fetchone()[0]==2
assert c.execute('SELECT COUNT(*) FROM favorites').fetchone()[0]==1
assert c.execute('SELECT COUNT(*) FROM vod_category_checks').fetchone()[0]==0
print('PASS: mixed VOD loading, on-demand verification, counts, focus, wrapper, version, and preserving v10→v11 migration')

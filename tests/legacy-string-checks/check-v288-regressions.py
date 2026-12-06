#!/usr/bin/env python3
"""v2.8.8 focused source and SQLite upgrade checks; not an Android compile."""
from pathlib import Path
import sqlite3,re
p=Path(__file__).resolve().parents[1]
src=p/'app/src/main/java/com/techgorb/iptv/nativeapp'
read=lambda path:(src/path).read_text()
repo=read('data/CatalogRepository.kt');db=read('data/TvDatabase.kt')
browser=read('ui/BrowserActivity.kt');stalker=read('provider/StalkerProvider.kt')
rails=read('ui/VodRailsAdapter.kt');m3u=read('provider/M3uProvider.kt')
history=read('ui/WatchHistory.kt')
assert 'uid="$module::$id"' in stalker and 'merged.putIfAbsent(item.uid,item)' in stalker
assert 'PRIMARY KEY(source_id,uid,kind)' in db
assert 'PRIMARY KEY(session,source_id,uid,kind)' in db
assert 'val uid: String = id' in read('data/Models.kt')
assert 'var page=(progress?.page ?: 0)+1' in browser
assert 'shouldRestartUnusableCursor' not in browser and 'shouldRestartFinishedEmptyCursor' not in browser
assert 'fun moreXtream' in repo and 'repository.moreXtream' in browser
assert 'for(kind in listOf(Kind.MOVIE,Kind.SERIES))' in repo
assert 'for((index,cat) in cats.withIndex())' not in repo
assert 'db.episodesForParent(source.id,item.name,item.categoryId)' in repo
assert 'val seenSeries=HashSet<String>()' in m3u
assert 'onLongClick=onFavorite' in rails
assert 'fun removeSource(context:Context,sourceId:Long)' in history
assert 'ParentalControls.locked(this,record.sourceId,type,record.categoryId)' in read('ui/HomeActivity.kt')
assert 'recoveryAttempts<2' in read('ui/PlayerActivity.kt')
assert (p/'gradle/wrapper/gradle-wrapper.jar').exists()
assert (p/'gradle/wrapper/gradle-wrapper.jar').stat().st_size>30000
# Real sqlite engine migration rehearsal from old v9. Do not merely grep migration strings.
conn=sqlite3.connect(':memory:');c=conn.cursor()
c.executescript("""CREATE TABLE sources(id INTEGER PRIMARY KEY, type TEXT);INSERT INTO sources VALUES (1,'STALKER');
CREATE TABLE media(source_id INTEGER NOT NULL,id TEXT NOT NULL,kind TEXT NOT NULL,category_id TEXT NOT NULL,category_name TEXT NOT NULL,name TEXT NOT NULL,url TEXT,artwork TEXT,extension TEXT,parent_id TEXT,subtitle TEXT,stalker_meta TEXT DEFAULT '',epg_id TEXT DEFAULT '',PRIMARY KEY(source_id,id,kind));
CREATE TABLE scan_media(session TEXT NOT NULL,source_id INTEGER NOT NULL,id TEXT NOT NULL,kind TEXT NOT NULL,category_id TEXT NOT NULL,category_name TEXT NOT NULL,name TEXT NOT NULL,url TEXT,artwork TEXT,extension TEXT,parent_id TEXT,subtitle TEXT,stalker_meta TEXT DEFAULT '',epg_id TEXT DEFAULT '',PRIMARY KEY(session,source_id,id,kind));
CREATE TABLE favorites(source_id INTEGER NOT NULL,id TEXT NOT NULL,kind TEXT NOT NULL,PRIMARY KEY(source_id,id,kind));
CREATE TABLE vod_page_progress(source_id INTEGER,kind TEXT,category_id TEXT,last_page INTEGER,finished INTEGER);
INSERT INTO media(source_id,id,kind,category_id,category_name,name) VALUES(1,'100','MOVIE','vod::5','Mixed','First movie');
INSERT INTO favorites VALUES(1,'100','MOVIE');
INSERT INTO vod_page_progress VALUES(1,'SERIES','vod::5',8,0);
""")
block=db.split('if (oldVersion < 10) {',1)[1].split('\n        }',1)[0]
identity="CASE WHEN kind IN ('MOVIE','SERIES') AND instr(category_id,'::')>0 THEN substr(category_id,1,instr(category_id,'::')-1)||'::'||id ELSE id END"
for sql in re.findall(r'db.execSQL\("([^\n]*?)"\)',block):c.execute(sql.replace('$identity',identity))
c.execute("INSERT INTO media(source_id,id,kind,category_id,category_name,name,uid) VALUES(1,'100','MOVIE','movie::5','Films','Other movie','movie::100')")
assert c.execute('SELECT count(*) FROM media').fetchone()[0]==2
assert c.execute('SELECT id FROM favorites').fetchone()[0]=='vod::100'
assert c.execute('SELECT count(*) FROM vod_page_progress').fetchone()[0]==0
print('PASS: v2.8.8 integration and v9→v10 SQLite upgrade/collision/favorite checks')

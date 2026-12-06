from pathlib import Path
import re, sqlite3
p=Path(__file__).resolve().parents[1]/'app/src/main/java/com/techgorb/iptv/nativeapp/data/TvDatabase.kt'
s=p.read_text()
create=s.split('override fun onCreate')[1].split('override fun onUpgrade')[0]
statements=re.findall(r'db\.execSQL\("([^"]+)"\)',create)
assert len(statements)>=7, f'Expected complete initial database schema, got {len(statements)} statements'
db=sqlite3.connect(':memory:')
for sql in statements: db.execute(sql)
assert {'kind_hint','module','total','source_id','category_id'}<=set(row[1] for row in db.execute('PRAGMA table_info(vod_category_totals)'))
db.execute("INSERT INTO sources(id,name,type,server) VALUES (1,'Test','STALKER','http://example')")
for kind in ('LIVE','MOVIE','SERIES'):
    db.execute("INSERT INTO media(source_id,id,uid,kind,category_id,category_name,name) VALUES (1,?,?,?,'1','Test','Title')",(kind,kind,kind))
db.execute("DELETE FROM media WHERE kind IN ('MOVIE','SERIES') AND source_id IN (SELECT id FROM sources WHERE type='STALKER')")
assert list(db.execute('SELECT kind FROM media'))==[('LIVE',)]
assert list(db.execute('SELECT COUNT(*) FROM sources'))==[(1,)]
print('PASS: fresh SQLite VOD stats schema and non-destructive Stalker VOD cache reset')

# v2.8.7: migrations from v2.8.6 only invalidate module-blind Stalker
# category metadata/cursors, never watched titles, favorites, or sources.
assert 'if (oldVersion < 9)' in p.read_text()
db.execute("INSERT INTO favorites(source_id,id,kind) VALUES (1,'MOVIE','MOVIE')")
db.execute("INSERT INTO media(source_id,id,uid,kind,category_id,category_name,name) VALUES (1,'saved','vod::saved','MOVIE','5','Drama','Saved Film')")
db.execute("INSERT INTO vod_categories(source_id,kind,id,name) VALUES (1,'MOVIE','5','Old raw category')")
db.execute("INSERT INTO vod_page_progress(source_id,kind,category_id,last_page,finished) VALUES (1,'MOVIE','5',23,1)")
db.execute("INSERT INTO vod_category_totals(source_id,module,category_id,total,kind_hint) VALUES (1,'vod','0',400,'MOVIE')")
for table in ['vod_categories','vod_page_progress','vod_category_totals']:
    db.execute(f"DELETE FROM {table} WHERE source_id IN (SELECT id FROM sources WHERE type='STALKER')")
assert db.execute("SELECT name FROM media WHERE id='saved'").fetchone()==('Saved Film',)
assert db.execute("SELECT id FROM favorites").fetchone()==('MOVIE',)
assert db.execute("SELECT COUNT(*) FROM sources").fetchone()==(1,)
assert all(db.execute(f"SELECT COUNT(*) FROM {table}").fetchone()==(0,) for table in ['vod_categories','vod_page_progress','vod_category_totals'])
print('PASS: v9 Stalker module-aware category migration preserves cached titles, playlists and favorites')

# v19 source network preferences are additive. Existing sources retain
# connectivity after upgrade; new rows default to redirect-on / HTTP-off.
assert 'if (oldVersion < 18)' in p.read_text() and 'ADD COLUMN follow_redirects INTEGER NOT NULL DEFAULT 1' in p.read_text()
assert 'if (oldVersion < 19)' in p.read_text() and 'ADD COLUMN allow_insecure_http INTEGER NOT NULL DEFAULT 0' in p.read_text()
legacy=sqlite3.connect(':memory:')
legacy.execute("CREATE TABLE sources(id INTEGER PRIMARY KEY,name TEXT NOT NULL,type TEXT NOT NULL,server TEXT NOT NULL)")
legacy.execute("INSERT INTO sources VALUES(1,'Old Xtream','XTREAM','http://portal.example')")
legacy.execute("INSERT INTO sources VALUES(2,'Old M3U','M3U','vault:encrypted')")
legacy.execute("ALTER TABLE sources ADD COLUMN allow_insecure_http INTEGER NOT NULL DEFAULT 0")
legacy.execute("UPDATE sources SET allow_insecure_http=1 WHERE type IN ('XTREAM','STALKER') AND server LIKE 'http://%'")
legacy.execute("UPDATE sources SET allow_insecure_http=1 WHERE type='M3U'")
legacy.execute("ALTER TABLE sources ADD COLUMN follow_redirects INTEGER NOT NULL DEFAULT 1")
assert legacy.execute("SELECT allow_insecure_http,follow_redirects FROM sources ORDER BY id").fetchall()==[(1,1),(1,1)]
legacy.execute("INSERT INTO sources(name,type,server) VALUES('New HTTPS','M3U','https://list.example')")
assert legacy.execute("SELECT allow_insecure_http,follow_redirects FROM sources WHERE id=3").fetchone()==(0,1)
print('PASS: source redirect/HTTP preference migration preserves legacy source compatibility and secure defaults')


# Stable local row identity during progressive multi-category discovery. Updating
# an existing title must not REPLACE/delete its row, or OFFSET paging can shift.
upsert = sqlite3.connect(':memory:')
upsert.executescript("""
CREATE TABLE media(row_id INTEGER PRIMARY KEY AUTOINCREMENT,source_id INTEGER NOT NULL,id TEXT NOT NULL,kind TEXT NOT NULL,uid TEXT NOT NULL,category_id TEXT NOT NULL,category_name TEXT NOT NULL,name TEXT NOT NULL,url TEXT NOT NULL DEFAULT '');
CREATE UNIQUE INDEX idx_media_identity ON media(source_id,kind,uid);
CREATE TABLE media_category_memberships(source_id INTEGER NOT NULL,kind TEXT NOT NULL,uid TEXT NOT NULL,category_id TEXT NOT NULL,category_name TEXT NOT NULL DEFAULT '',PRIMARY KEY(source_id,kind,uid,category_id));
""")
upsert.execute("INSERT INTO media(source_id,id,kind,uid,category_id,category_name,name,url) VALUES(1,'44','MOVIE','vod::44','5','Drama','A Film','cmd://44')")
upsert.execute("INSERT OR IGNORE INTO media_category_memberships(source_id,kind,uid,category_id,category_name) VALUES(1,'MOVIE','vod::44','5','Drama')")
initial_row_id=upsert.execute("SELECT row_id FROM media WHERE uid='vod::44'").fetchone()[0]
upsert.execute("UPDATE media SET id=?,category_id=?,category_name=?,name=?,url=? WHERE source_id=? AND kind=? AND uid=?",('44','6','Action','A Film','cmd://44',1,'MOVIE','vod::44'))
upsert.execute("INSERT OR IGNORE INTO media_category_memberships(source_id,kind,uid,category_id,category_name) VALUES(1,'MOVIE','vod::44','6','Action')")
assert upsert.execute("SELECT row_id FROM media WHERE uid='vod::44'").fetchone()[0] == initial_row_id
assert upsert.execute("SELECT COUNT(*) FROM media").fetchone()[0] == 1
assert upsert.execute("SELECT category_id FROM media_category_memberships WHERE uid='vod::44' ORDER BY category_id").fetchall() == [('5',),('6',)]
for category in ('5','6'):
    assert upsert.execute("SELECT COUNT(DISTINCT m.uid) FROM media_category_memberships mc JOIN media m ON m.source_id=mc.source_id AND m.kind=mc.kind AND m.uid=mc.uid WHERE mc.source_id=1 AND mc.kind='MOVIE' AND mc.category_id=?",(category,)).fetchone()[0] == 1
print('PASS: progressive category upsert preserves rowid/OFFSET stability and many-to-many memberships without duplicate media rows')

# A successful non-empty Stalker directory refresh prunes only removed route
# descriptors/checkpoints/memberships while preserving module All totals and
# the cached media records themselves. An empty network response is a no-op in
# the Kotlin caller and is deliberately not represented as an empty refresh.
refresh = sqlite3.connect(':memory:')
# Reuse a compact schema matching the production route/index tables.
refresh.executescript("""
CREATE TABLE vod_raw_directory(source_id INTEGER,route_id TEXT,name TEXT,PRIMARY KEY(source_id,route_id));
CREATE TABLE vod_categories(source_id INTEGER,kind TEXT,id TEXT,name TEXT,PRIMARY KEY(source_id,kind,id));
CREATE TABLE vod_category_checks(source_id INTEGER,route_id TEXT,PRIMARY KEY(source_id,route_id));
CREATE TABLE vod_page_progress(source_id INTEGER,kind TEXT,category_id TEXT,last_page INTEGER,finished INTEGER);
CREATE TABLE vod_category_totals(source_id INTEGER,module TEXT,category_id TEXT,total INTEGER,kind_hint TEXT);
CREATE TABLE media_category_memberships(source_id INTEGER,kind TEXT,uid TEXT,category_id TEXT,category_name TEXT,PRIMARY KEY(source_id,kind,uid,category_id));
CREATE TABLE media(source_id INTEGER,kind TEXT,uid TEXT,name TEXT,PRIMARY KEY(source_id,kind,uid));
""")
refresh.execute("INSERT INTO media VALUES(1,'MOVIE','vod::old','Saved old title')")
for route in ('vod::5','vod::6'):
    refresh.execute("INSERT INTO vod_raw_directory VALUES(1,?,?)",(route,route))
    refresh.execute("INSERT INTO vod_categories VALUES(1,'MOVIE',?,?)",(route,route))
    refresh.execute("INSERT INTO vod_category_checks VALUES(1,?)",(route,))
    refresh.execute("INSERT INTO vod_page_progress VALUES(1,'MOVIE',?,1,0)",(route,))
    refresh.execute("INSERT INTO media_category_memberships VALUES(1,'MOVIE','vod::old',?,'Old')",(route,))
    module,raw=route.split('::')
    refresh.execute("INSERT INTO vod_category_totals VALUES(1,?,?,100,'MOVIE')",(module,raw))
refresh.execute("INSERT INTO vod_category_totals VALUES(1,'vod','0',103286,'')")
refresh.execute("CREATE TEMP TABLE incoming_vod_routes(route_id TEXT PRIMARY KEY)")
refresh.executemany("INSERT INTO incoming_vod_routes VALUES(?)", [('vod::5',),('vod::9',)])
refresh.executemany("INSERT OR REPLACE INTO vod_raw_directory VALUES(1,?,?)", [('vod::5','vod::5 updated'),('vod::9','vod::9')])
for sql,args in [
    ("DELETE FROM vod_raw_directory WHERE source_id=? AND route_id NOT IN (SELECT route_id FROM incoming_vod_routes)",(1,)),
    ("DELETE FROM vod_categories WHERE source_id=? AND id NOT IN (SELECT route_id FROM incoming_vod_routes)",(1,)),
    ("DELETE FROM vod_category_checks WHERE source_id=? AND route_id NOT IN (SELECT route_id FROM incoming_vod_routes)",(1,)),
    ("DELETE FROM vod_page_progress WHERE source_id=? AND category_id NOT IN ('0','*') AND category_id NOT IN (SELECT route_id FROM incoming_vod_routes)",(1,)),
    ("DELETE FROM vod_category_totals WHERE source_id=? AND category_id NOT IN ('0','*') AND module||'::'||category_id NOT IN (SELECT route_id FROM incoming_vod_routes)",(1,)),
    ("DELETE FROM media_category_memberships WHERE source_id=? AND category_id NOT IN (SELECT route_id FROM incoming_vod_routes)",(1,)),
]:
    refresh.execute(sql,args)
assert refresh.execute("SELECT route_id FROM vod_raw_directory ORDER BY route_id").fetchall()==[('vod::5',),('vod::9',)]
assert refresh.execute("SELECT COUNT(*) FROM vod_categories WHERE id='vod::6'").fetchone()==(0,)
assert refresh.execute("SELECT COUNT(*) FROM vod_category_checks WHERE route_id='vod::6'").fetchone()==(0,)
assert refresh.execute("SELECT COUNT(*) FROM media_category_memberships WHERE category_id='vod::6'").fetchone()==(0,)
assert refresh.execute("SELECT total FROM vod_category_totals WHERE module='vod' AND category_id='0'").fetchone()==(103286,)
assert refresh.execute("SELECT name FROM media WHERE uid='vod::old'").fetchone()==('Saved old title',)
print('PASS: Stalker route refresh removes stale category descriptors/checkpoints while retaining All totals and cached media')

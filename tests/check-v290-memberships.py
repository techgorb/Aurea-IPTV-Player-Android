#!/usr/bin/env python3
"""Executable SQLite schema/membership regression, without Android device dependencies."""
import re,sqlite3
from pathlib import Path
path=Path(__file__).resolve().parents[1]/'app/src/main/java/com/techgorb/iptv/nativeapp/data/TvDatabase.kt'
s=path.read_text()
on_create=s.split('override fun onCreate')[1].split('override fun onUpgrade')[0]
helper=s.split('private fun createMembershipTable')[1].split('private fun createRawVodDirectoryTable')[0]
raw_dir=s.split('private fun createRawVodDirectoryTable')[1].split('fun rawVodDirectory')[0]
conn=sqlite3.connect(':memory:')
for block in (on_create,helper,raw_dir):
    for q in re.findall(r'db\.execSQL\("([^"]+)"\)',block):
        conn.execute(q)
conn.execute("INSERT INTO sources(id,name,type,server) VALUES(1,'Test','STALKER','http://localhost')")
# First version of title is in category 7. Later version is in category 9.
for category in ('vod::7','vod::9'):
    conn.execute("INSERT OR REPLACE INTO media(source_id,id,kind,uid,category_id,category_name,name) VALUES(1,'123','MOVIE','vod::123',?,?,?)",
                 (category,'Category', 'Cross Genre Film'))
    conn.execute("INSERT OR IGNORE INTO media_category_memberships(source_id,kind,uid,category_id,category_name) VALUES(1,'MOVIE','vod::123',?,'Category')",(category,))
query='''SELECT m.id FROM media m WHERE m.source_id=? AND m.kind=? AND
EXISTS(SELECT 1 FROM media_category_memberships mc WHERE mc.source_id=m.source_id
AND mc.kind=m.kind AND mc.uid=m.uid AND mc.category_id=?)'''
assert conn.execute(query,(1,'MOVIE','vod::7')).fetchall()==[('123',)]
assert conn.execute(query,(1,'MOVIE','vod::9')).fetchall()==[('123',)]
assert conn.execute('SELECT count(*) FROM media').fetchone()[0]==1
# v11 -> v12 migration must not drop source, media or favorites.
conn.execute("INSERT INTO favorites(source_id,id,kind) VALUES(1,'vod::123','MOVIE')")
branch=s.split('if (oldVersion < 12) {',1)[1].split('\n        }',1)[0]
commands=re.findall(r'db\.execSQL\("([^"]+)"\)',branch)
for statement in commands:
    if statement.startswith('INSERT OR IGNORE INTO media_category_memberships'):
        conn.execute(statement)
    elif statement.startswith('DELETE '):
        conn.execute(statement.replace('$stalker',"SELECT id FROM sources WHERE type='STALKER'"))
assert conn.execute('SELECT count(*) FROM media').fetchone()[0]==1
assert conn.execute('SELECT count(*) FROM favorites').fetchone()[0]==1
assert conn.execute('SELECT count(*) FROM sources').fetchone()[0]==1
assert 'media_category_memberships' in s and 'createRawVodDirectoryTable' in s
assert 'media_category_memberships mc JOIN media m ON m.source_id=mc.source_id' in s
print('PASS: SQLite membership joins, category retention, migration preserves media/favorites/source')

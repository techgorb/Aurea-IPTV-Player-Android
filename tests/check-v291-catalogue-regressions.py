#!/usr/bin/env python3
"""Regression tests for the v2.9.1 Stalker catalogue and UI data bridge.
Android-independent SQLite checks; not a Gradle or device compilation test.
"""
from pathlib import Path
import re
import sqlite3

root=Path(__file__).resolve().parents[1]
db=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/data/TvDatabase.kt').read_text()
repo=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/data/CatalogRepository.kt').read_text()
browser=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/BrowserActivity.kt').read_text()
rails=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/VodRailsAdapter.kt').read_text()

def create():
    con=sqlite3.connect(':memory:')
    for part in (db.split('override fun onCreate')[1].split('override fun onUpgrade')[0],
                 db.split('private fun createMembershipTable')[1].split('private fun createRawVodDirectoryTable')[0],
                 db.split('private fun createRawVodDirectoryTable')[1].split('fun rawVodDirectory')[0]):
        for sql in re.findall(r'db\.execSQL\("([^"\n]+)"\)',part):
            con.execute(sql)
    return con

con=create()
con.execute("INSERT INTO sources(id,name,type,server) VALUES(1,'Portal','STALKER','https://invalid.example')")
# First page is already cached; a new title on page 2 has an earlier name.
for uid,title,cat in [('vod::1','Zoo','vod::7'),('vod::2','Yellow','vod::7'),('vod::3','Movie','vod::9')]:
    con.execute("INSERT INTO media(source_id,id,kind,uid,category_id,category_name,name) VALUES(1,?,'MOVIE',?,?,?,?)",
                (uid.split('::')[1],uid,cat,'Genre',title))
    con.execute("INSERT INTO media_category_memberships(source_id,kind,uid,category_id) VALUES(1,'MOVIE',?,?)",(uid,cat))

query="""SELECT m.uid,m.name FROM media_category_memberships mc JOIN media m
    ON m.source_id=mc.source_id AND m.kind=mc.kind AND m.uid=mc.uid
    WHERE mc.source_id=? AND mc.kind=? AND mc.category_id=?
    ORDER BY mc.rowid ASC LIMIT ? OFFSET ?"""
first=con.execute(query,('1','MOVIE','vod::7',2,0)).fetchall()
assert first==[('vod::1','Zoo'),('vod::2','Yellow')]
con.execute("INSERT INTO media(source_id,id,kind,uid,category_id,category_name,name) VALUES(1,'4','MOVIE','vod::4','vod::7','Genre','Apple')")
con.execute("INSERT INTO media_category_memberships(source_id,kind,uid,category_id) VALUES(1,'MOVIE','vod::4','vod::7')")
assert con.execute(query,('1','MOVIE','vod::7',2,0)).fetchall()==first
assert con.execute(query,('1','MOVIE','vod::7',2,2)).fetchall()==[('vod::4','Apple')]
assert 'ORDER BY mc.rowid ASC LIMIT ? OFFSET ?' in db
assert 'db.railMedia(source.id,requestedKind,cat.id' in browser
assert 'if(offset==0 && fromCache.isNotEmpty())' in browser
assert 'holder.warmPrefetchScheduled=true' in rails
# Older media may be correctly associated with several category IDs.
con.execute("INSERT INTO media_category_memberships(source_id,kind,uid,category_id) VALUES(1,'MOVIE','vod::1','vod::9')")
assert con.execute(query,('1','MOVIE','vod::9',10,0)).fetchall()==[('vod::3','Movie'),('vod::1','Zoo')]
# Inconclusive first-page responses should not become permanent 'checked' rows.
assert 'if(sample.entries.isEmpty() && sample.totalReported>0)' in repo and 'failedInGroup++' in repo
assert 'sample!=null && (sample.entries.isNotEmpty() || sample.totalReported==0)'  in repo
# A previously discovered mixed category must retain observed movie/series membership.
assert 'val observedBefore=' in db and 'entries.map {it.kind}.filter {it!=Kind.LIVE}+observedBefore' in db
models=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/data/Models.kt').read_text()
assert 'CatalogCountPolicy.dominantSampleKind(movieSamples,seriesSamples)' in db
assert 'fun dominantSampleKind(movieSamples:Int, seriesSamples:Int)' in models
# Upgrade invalidates only Stalker discovery metadata, not cached playback/media records.
upgrade=db.split('if (oldVersion < 13) {',1)[1].split('\n        }',1)[0]
for q in re.findall(r'db\.execSQL\("([^"\n]+)"\)',upgrade):
    con.execute(q.replace('$stalker',"SELECT id FROM sources WHERE type='STALKER'"))
assert con.execute('SELECT COUNT(*) FROM media').fetchone()[0]==4
assert con.execute('SELECT COUNT(*) FROM media_category_memberships').fetchone()[0]==5
assert con.execute('SELECT COUNT(*) FROM sources').fetchone()[0]==1
resolver=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/provider/SourceMediaResolver.kt').read_text()
assert 'SourceMediaResolver.resolve(db.applicationContext(), source, item)' in repo
assert 'if (item.kind == Kind.LIVE) provider.playUrl(item) else provider.vodPlayUrl(item)' in resolver
assert 'searchFound["${it.sourceId}:${it.kind}:${it.uid}"]=it' in browser
assert 'searchFound["${it.sourceId}:${it.kind}:${it.id}"]=it' not in browser
assert 'fun invalidateStalkerVodVerification(sourceId:Long)' in db
for page in ('ui/SettingsActivity.kt','data/SourceRefreshWorker.kt','ui/SourceActivity.kt'):
    assert 'invalidateStalkerVodVerification' in (root/'app/src/main/java/com/techgorb/iptv/nativeapp'/page).read_text(),page

print('PASS v2.9.1: stable All rail order, cross-category membership, quick first paint, deferred failed probes, compatible metadata-only migration')

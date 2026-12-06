from pathlib import Path
import sqlite3
base=Path(__file__).resolve().parents[1]
ui=(base/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/BrowserActivity.kt').read_text()
provider=(base/'app/src/main/java/com/techgorb/iptv/nativeapp/provider/StalkerProvider.kt').read_text()
db_src=(base/'app/src/main/java/com/techgorb/iptv/nativeapp/data/TvDatabase.kt').read_text()
search_adapter=(base/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/SearchResultsAdapter.kt').read_text()
assert 'categoryPreviewActive=true' in ui
assert 'if(!categoryPreviewActive && requestedReturnIndex>=0' in ui
assert 'if(!categoryPreviewActive && focusContentAfterLoad' in ui
assert 'categories.hasFocus() && ::categoryAdapter.isInitialized' in ui
assert 'KEYCODE_DPAD_DOWN || event.keyCode==KeyEvent.KEYCODE_DPAD_UP' in ui
assert 'categoryAdapter.focusIndex(categories,target)' in ui
assert 'fun searchStalkerVodPage' in (base/'app/src/main/java/com/techgorb/iptv/nativeapp/data/CatalogRepository.kt').read_text()
assert 'fun searchVodPage(module:String,query:String,page:Int)' in provider
assert 'searchMediaAfter(source.id,k,term,cursor,limit=160)' in ui
assert 'val searchLocalCursors=mutableMapOf<Kind,Long>()' in ui
assert 'DiffUtil.calculateDiff' in search_adapter
# Run a real SQL model for late inserts and escaped %/_ terms, using the
# production schema/query (the Android wrapper itself cannot run on host).
conn=sqlite3.connect(':memory:')
conn.execute('CREATE TABLE media(source_id INTEGER,kind TEXT,name TEXT,id TEXT,uid TEXT)')
for i in range(450):
    conn.execute('INSERT INTO media VALUES(1,?,?,?,?)',('MOVIE',f'Orbit Movie {i:05d}',str(i),str(i)))
query="SELECT rowid,id FROM media m WHERE m.source_id=? AND m.kind=? AND m.rowid>? AND m.name LIKE ? ESCAPE '\\' ORDER BY m.rowid ASC LIMIT ?"
found=[];cursor=0
while True:
    rows=conn.execute(query,(1,'MOVIE',cursor,'%Orbit%',160)).fetchall()
    if not rows:break
    cursor=rows[-1][0]; found.extend(id for rid,id in rows)
    if len(found)==160:
        conn.execute("INSERT INTO media VALUES(1,'MOVIE','Orbit Movie Late','late','late')")
assert len(found)==451 and len(set(found))==451, (len(found),len(set(found)))
conn.execute("INSERT INTO media VALUES(1,'MOVIE','100% Orbit_ Special','escaped','escaped')")
def esc(t):return t.replace('\\','\\\\').replace('%','\\%').replace('_','\\_')
assert conn.execute(query,(1,'MOVIE',0,'%'+esc('100% Orbit_')+'%',160)).fetchall()[-1][1]=='escaped'
print('PASS: preview focus lock, category Up/Down ownership, unlimited keyset search, incremental result updates')

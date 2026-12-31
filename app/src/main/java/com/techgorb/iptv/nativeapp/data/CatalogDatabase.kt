package com.techgorb.iptv.nativeapp.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.DatabaseUtils
import java.util.concurrent.ConcurrentHashMap
import java.util.Locale
import com.techgorb.iptv.nativeapp.ui.WatchHistory
import com.techgorb.iptv.nativeapp.provider.StalkerProvider
import com.techgorb.iptv.nativeapp.provider.XtreamM3uApiCapability
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Rating / year read from the provider's stored metadata JSON (no JSON1 needed). Unknown → -1, sorted last. */
private const val RATING_SQL = "(CASE WHEN instr(m.stalker_meta,'\"rating\":\"')>0 THEN CAST(substr(m.stalker_meta,instr(m.stalker_meta,'\"rating\":\"')+10,5) AS REAL) " +
    "WHEN instr(m.stalker_meta,'\"rating\":')>0 THEN CAST(substr(m.stalker_meta,instr(m.stalker_meta,'\"rating\":')+9,5) AS REAL) " +
    "WHEN instr(m.stalker_meta,'\"rating_imdb\":\"')>0 THEN CAST(substr(m.stalker_meta,instr(m.stalker_meta,'\"rating_imdb\":\"')+15,5) AS REAL) ELSE -1 END)"
private const val YEAR_SQL = "(CASE WHEN instr(m.stalker_meta,'\"year\":\"')>0 THEN CAST(substr(m.stalker_meta,instr(m.stalker_meta,'\"year\":\"')+8,4) AS INTEGER) " +
    "WHEN instr(m.stalker_meta,'\"year\":')>0 THEN CAST(substr(m.stalker_meta,instr(m.stalker_meta,'\"year\":')+7,4) AS INTEGER) " +
    "WHEN instr(m.stalker_meta,'\"release_date\":\"')>0 THEN CAST(substr(m.stalker_meta,instr(m.stalker_meta,'\"release_date\":\"')+16,4) AS INTEGER) " +
    "WHEN instr(m.name,'(20')>0 THEN CAST(substr(m.name,instr(m.name,'(20')+1,4) AS INTEGER) " +
    "WHEN instr(m.name,'(19')>0 THEN CAST(substr(m.name,instr(m.name,'(19')+1,4) AS INTEGER) ELSE -1 END)"

class CatalogDatabase(context: Context) : SQLiteOpenHelper(context, "iptv_native.db", null, 22) {
    private val appContext=context.applicationContext
    fun applicationContext():Context = appContext
    init {setWriteAheadLoggingEnabled(true)}

    companion object {
        /** Live category lists by source, with the table check they were read at (see categories()). */
        private val liveCategoryCache=java.util.concurrent.ConcurrentHashMap<Long,Pair<String,List<Category>>>()
        private val typeCounts=ConcurrentHashMap<String,Pair<Long,Long>>()
        private const val CLEANUP_PREFS = "aurea_source_cleanup"
        private const val CLEANUP_KEY = "pending_ids"
        private val REPAIRED = java.util.Collections.newSetFromMap(ConcurrentHashMap<Long,Boolean>())
        /** One background thread for deleted-source clean-up. */
        private val CLEANUP = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "aurea-source-cleanup").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
        /** Resume an unfinished clean-up (e.g. the app was closed right after a delete). */
        fun resumeSourceCleanup(context: Context) {
            val app=context.applicationContext
            if (app.getSharedPreferences(CLEANUP_PREFS, Context.MODE_PRIVATE).getStringSet(CLEANUP_KEY, emptySet()).isNullOrEmpty()) return
            CLEANUP.execute { runCatching { CatalogDatabase(app).use { it.runSourceCleanup() } } }
        }
        private val decodedSourceCache=ConcurrentHashMap<Long,Source>()
        private val sourceCacheLock=Any()
        /** Every source, in id order: read once, dropped whenever a source is added, changed or removed. */
        @Volatile private var sourceListCache:List<Source>? = null
        private fun invalidateSource(id:Long)=synchronized(sourceCacheLock) {
            decodedSourceCache.remove(id)
            sourceListCache = null
        }
        /** Call after anything writes the sources table outside this class (restore, repair). */
    }
    private fun sourceRow(c:Cursor):Source = synchronized(sourceCacheLock) {
        val id=c.getLong(0)
        decodedSourceCache[id] ?: run {
            val type=SourceType.valueOf(c.getString(2))
            var recovery=false
            val rawServer=c.getString(3).orEmpty()
            val server=if(type==SourceType.M3U && rawServer.startsWith("vault:"))
                try {CredentialVault.decrypt(rawServer)}
                catch(_:Exception) {recovery=true; ""}
            else rawServer
            val password=try {CredentialVault.decrypt(c.getString(5).orEmpty())}
                catch(_:Exception) {recovery=true; ""}
            Source(id,c.getString(1),type,server,c.getString(4).orEmpty(),
                password,c.getString(6).orEmpty(),c.getString(7) ?: "auto",
                credentialRecoveryNeeded=recovery, followRedirects=true,
                allowInsecureHttp=true).also {decodedSourceCache[id]=it}
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE sources(id INTEGER PRIMARY KEY AUTOINCREMENT,name TEXT NOT NULL,type TEXT NOT NULL,server TEXT NOT NULL,username TEXT,password TEXT,mac TEXT,m3u_mode TEXT,follow_redirects INTEGER NOT NULL DEFAULT 1,allow_insecure_http INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE media(source_id INTEGER NOT NULL,id TEXT NOT NULL,kind TEXT NOT NULL,category_id TEXT NOT NULL,category_name TEXT NOT NULL,name TEXT NOT NULL,url TEXT,artwork TEXT,extension TEXT,parent_id TEXT,subtitle TEXT,stalker_meta TEXT DEFAULT '',epg_id TEXT DEFAULT '',uid TEXT NOT NULL,provider_added_at INTEGER NOT NULL DEFAULT 0,PRIMARY KEY(source_id,uid,kind))")
        db.execSQL("CREATE INDEX idx_media_cat ON media(source_id,kind,category_id,name COLLATE NOCASE)")
        db.execSQL("CREATE INDEX idx_media_browse ON media(source_id,kind,name COLLATE NOCASE)")
        db.execSQL("CREATE INDEX idx_media_raw ON media(source_id,kind,id)")
        // A–Z across several sources at once, read in order straight from the index.
        db.execSQL("CREATE INDEX idx_media_kind_name ON media(kind,name COLLATE NOCASE)")
        // Find episodes of a single show without scanning a 200K-title library.
        db.execSQL("CREATE INDEX idx_media_parent ON media(source_id,kind,parent_id,name COLLATE NOCASE)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_media_added ON media(source_id,kind,provider_added_at)")
        db.execSQL("CREATE TABLE scan_media(session TEXT NOT NULL,source_id INTEGER NOT NULL,id TEXT NOT NULL,kind TEXT NOT NULL,category_id TEXT NOT NULL,category_name TEXT NOT NULL,name TEXT NOT NULL,url TEXT,artwork TEXT,extension TEXT,parent_id TEXT,subtitle TEXT,stalker_meta TEXT DEFAULT '',epg_id TEXT DEFAULT '',uid TEXT NOT NULL,provider_added_at INTEGER NOT NULL DEFAULT 0,PRIMARY KEY(session,source_id,uid,kind))")
        createMembershipTable(db)
        createScanMembershipTable(db)
        createScanLookupIndex(db)
        createRawVodDirectoryTable(db)
        createMediaSearchIndex(db)
        db.execSQL("CREATE TABLE vod_categories(source_id INTEGER NOT NULL,kind TEXT NOT NULL,id TEXT NOT NULL,name TEXT NOT NULL,PRIMARY KEY(source_id,kind,id))")
        db.execSQL("CREATE TABLE vod_category_totals(source_id INTEGER NOT NULL,module TEXT NOT NULL,category_id TEXT NOT NULL,total INTEGER NOT NULL,kind_hint TEXT NOT NULL DEFAULT '',PRIMARY KEY(source_id,module,category_id))")
        db.execSQL("CREATE TABLE favorites(source_id INTEGER NOT NULL,id TEXT NOT NULL,kind TEXT NOT NULL,PRIMARY KEY(source_id,id,kind))")
        db.execSQL("CREATE TABLE vod_page_progress(source_id INTEGER NOT NULL,kind TEXT NOT NULL,category_id TEXT NOT NULL,last_page INTEGER NOT NULL,finished INTEGER NOT NULL DEFAULT 0,PRIMARY KEY(source_id,kind,category_id))")
        db.execSQL("CREATE TABLE vod_category_checks(source_id INTEGER NOT NULL,route_id TEXT NOT NULL,PRIMARY KEY(source_id,route_id))")
        db.execSQL("CREATE TABLE stalker_index_progress(source_id INTEGER NOT NULL,route_id TEXT NOT NULL,last_page INTEGER NOT NULL DEFAULT 0,last_signature TEXT NOT NULL DEFAULT '',repeat_count INTEGER NOT NULL DEFAULT 0,finished INTEGER NOT NULL DEFAULT 0,page_size INTEGER NOT NULL DEFAULT 0,PRIMARY KEY(source_id,route_id))")
        createEpgTables(db)
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            // Additive migration: NEVER reset the existing Live TV, sources, or favorites.
            db.execSQL("ALTER TABLE media ADD COLUMN stalker_meta TEXT DEFAULT ''")
            db.execSQL("ALTER TABLE scan_media ADD COLUMN stalker_meta TEXT DEFAULT ''")
            db.execSQL("CREATE TABLE IF NOT EXISTS vod_categories(source_id INTEGER NOT NULL,kind TEXT NOT NULL,id TEXT NOT NULL,name TEXT NOT NULL,PRIMARY KEY(source_id,kind,id))")
        }
        if (oldVersion < 3) {
            // v2.0.6 mapped raw portal categories into both content kinds and
            // cached partial lists. Rebuild VOD metadata, retaining all live
            // channels, sources and favorites. This runs only on upgrade.
            db.execSQL("DELETE FROM media WHERE kind IN ('MOVIE','SERIES') AND source_id IN (SELECT id FROM sources WHERE type='STALKER')")
            db.execSQL("DELETE FROM vod_categories WHERE source_id IN (SELECT id FROM sources WHERE type='STALKER')")
        }
        if (oldVersion < 4) {
            db.execSQL("CREATE TABLE IF NOT EXISTS vod_category_totals(source_id INTEGER NOT NULL,module TEXT NOT NULL,category_id TEXT NOT NULL,total INTEGER NOT NULL,kind_hint TEXT NOT NULL DEFAULT '',PRIMARY KEY(source_id,module,category_id))")
            // Older native releases sent genre=<category> for VOD and could
            // misclassify category rows. Rebuild ONLY Stalker VOD cache.
            db.execSQL("DELETE FROM media WHERE kind IN ('MOVIE','SERIES') AND source_id IN (SELECT id FROM sources WHERE type='STALKER')")
            db.execSQL("DELETE FROM vod_categories WHERE source_id IN (SELECT id FROM sources WHERE type='STALKER')")
        }
        if (oldVersion < 5) {
            // Pre-2.0.9 cached only observed categories. The new provider
            // directory is authoritative; replace stale VOD metadata only.
            // Live TV, saved sources and favorites are intentionally untouched.
            db.execSQL("DELETE FROM media WHERE kind IN ('MOVIE','SERIES') AND source_id IN (SELECT id FROM sources WHERE type='STALKER')")
            db.execSQL("DELETE FROM vod_categories WHERE source_id IN (SELECT id FROM sources WHERE type='STALKER')")
            db.execSQL("DELETE FROM vod_category_totals WHERE source_id IN (SELECT id FROM sources WHERE type='STALKER')")
        }
        if (oldVersion < 6) {
            db.execSQL("CREATE TABLE IF NOT EXISTS vod_page_progress(source_id INTEGER NOT NULL,kind TEXT NOT NULL,category_id TEXT NOT NULL,last_page INTEGER NOT NULL,finished INTEGER NOT NULL DEFAULT 0,PRIMARY KEY(source_id,kind,category_id))")
        }
        if (oldVersion < 7) {
            db.execSQL("ALTER TABLE media ADD COLUMN epg_id TEXT DEFAULT ''")
            db.execSQL("ALTER TABLE scan_media ADD COLUMN epg_id TEXT DEFAULT ''")
            createEpgTables(db)
        }
        if (oldVersion < 8) {
            // The old BINARY category-name index could not satisfy our
            // COLLATE NOCASE sort. Avoid SQLite creating a temp sort for
            // every deep VOD page in All and category views.
            db.execSQL("DROP INDEX IF EXISTS idx_media_cat")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_media_cat ON media(source_id,kind,category_id,name COLLATE NOCASE)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_media_browse ON media(source_id,kind,name COLLATE NOCASE)")
        }
        if (oldVersion < 9) {
            // Old native releases merged provider namespaces by numeric ID.
            // Re-discover only Stalker VOD directories and pagination cursors;
            // never erase sources, favorites, Live TV or already cached media.
            val ids="SELECT id FROM sources WHERE type='STALKER'"
            db.execSQL("DELETE FROM vod_categories WHERE source_id IN ($ids)")
            db.execSQL("DELETE FROM vod_page_progress WHERE source_id IN ($ids)")
            db.execSQL("DELETE FROM vod_category_totals WHERE source_id IN ($ids)")
        }
        if (oldVersion < 10) {
            db.execSQL("DELETE FROM vod_page_progress WHERE source_id IN (SELECT id FROM sources WHERE type='STALKER')")
            // The old primary key (source,id,kind) silently overwrote different
            // Stalker modules with the same provider ID. Rebuild transactionally;
            // raw IDs remain intact for stream playback. Upgrade never resets sources.
            db.execSQL("ALTER TABLE media RENAME TO media_v9_backup")
            db.execSQL("ALTER TABLE scan_media RENAME TO scan_media_v9_backup")
            db.execSQL("CREATE TABLE media(source_id INTEGER NOT NULL,id TEXT NOT NULL,kind TEXT NOT NULL,category_id TEXT NOT NULL,category_name TEXT NOT NULL,name TEXT NOT NULL,url TEXT,artwork TEXT,extension TEXT,parent_id TEXT,subtitle TEXT,stalker_meta TEXT DEFAULT '',epg_id TEXT DEFAULT '',uid TEXT NOT NULL,PRIMARY KEY(source_id,uid,kind))")
            db.execSQL("CREATE TABLE scan_media(session TEXT NOT NULL,source_id INTEGER NOT NULL,id TEXT NOT NULL,kind TEXT NOT NULL,category_id TEXT NOT NULL,category_name TEXT NOT NULL,name TEXT NOT NULL,url TEXT,artwork TEXT,extension TEXT,parent_id TEXT,subtitle TEXT,stalker_meta TEXT DEFAULT '',epg_id TEXT DEFAULT '',uid TEXT NOT NULL,PRIMARY KEY(session,source_id,uid,kind))")
            val identity = "CASE WHEN kind IN ('MOVIE','SERIES') AND instr(category_id,'::')>0 THEN substr(category_id,1,instr(category_id,'::')-1)||'::'||id ELSE id END"
            db.execSQL("INSERT OR REPLACE INTO media SELECT source_id,id,kind,category_id,category_name,name,url,artwork,extension,parent_id,subtitle,stalker_meta,epg_id,$identity FROM media_v9_backup")
            db.execSQL("INSERT OR REPLACE INTO scan_media SELECT session,source_id,id,kind,category_id,category_name,name,url,artwork,extension,parent_id,subtitle,stalker_meta,epg_id,$identity FROM scan_media_v9_backup")
            // Favorites reference local media identity, not a portal's raw ID.
            db.execSQL("UPDATE OR IGNORE favorites SET id=(SELECT uid FROM media m WHERE m.source_id=favorites.source_id AND m.kind=favorites.kind AND m.id=favorites.id LIMIT 1) WHERE EXISTS (SELECT 1 FROM media m WHERE m.source_id=favorites.source_id AND m.kind=favorites.kind AND m.id=favorites.id)")
            db.execSQL("DROP TABLE media_v9_backup")
            db.execSQL("DROP TABLE scan_media_v9_backup")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_media_cat ON media(source_id,kind,category_id,name COLLATE NOCASE)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_media_browse ON media(source_id,kind,name COLLATE NOCASE)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_media_raw ON media(source_id,kind,id)")
        }
        if (oldVersion < 11) {
            // The previous native release published all categories of a mixed
            // type=vod directory in BOTH Movies and Series. Clear only that
            // unverified routing metadata and old category cursors. Cached
            // media, saved sources, Live TV, favorites and watch history stay.
            val stalker="SELECT id FROM sources WHERE type='STALKER'"
            db.execSQL("DELETE FROM vod_categories WHERE source_id IN ($stalker)")
            db.execSQL("DELETE FROM vod_page_progress WHERE source_id IN ($stalker)")
            db.execSQL("DELETE FROM vod_category_totals WHERE source_id IN ($stalker)")
            db.execSQL("CREATE TABLE IF NOT EXISTS vod_category_checks(source_id INTEGER NOT NULL,route_id TEXT NOT NULL,PRIMARY KEY(source_id,route_id))")
            db.execSQL("DELETE FROM vod_category_checks WHERE source_id IN ($stalker)")
        }
        if (oldVersion < 12) {
            createMembershipTable(db)
            createRawVodDirectoryTable(db)
            db.execSQL("INSERT OR IGNORE INTO media_category_memberships(source_id,kind,uid,category_id,category_name) SELECT source_id,kind,uid,category_id,category_name FROM media WHERE category_id<>'' AND category_id<>'0' AND category_id<>'*'")
            // Old route verification marked a page complete even when its
            // secondary category IDs were ignored. Retry only Stalker probes.
            val stalker="SELECT id FROM sources WHERE type='STALKER'"
            db.execSQL("DELETE FROM vod_category_checks WHERE source_id IN ($stalker)")
            db.execSQL("DELETE FROM vod_page_progress WHERE source_id IN ($stalker) AND kind IN ('MOVIE','SERIES')")
            db.execSQL("DELETE FROM vod_category_totals WHERE source_id IN ($stalker)")
            db.execSQL("DELETE FROM vod_categories WHERE source_id IN ($stalker)")
        }
        if (oldVersion < 13) {
            // Re-evaluate native 2.9.0's provisional type=vod directory and
            // first-page cursors. Preserve every media row, membership, source,
            // favorite and watch-history record: only discovery metadata is
            // invalidated. This also prevents obsolete empty-row checkpoints.
            val stalker="SELECT id FROM sources WHERE type='STALKER'"
            db.execSQL("DELETE FROM vod_categories WHERE source_id IN ($stalker)")
            db.execSQL("DELETE FROM vod_raw_directory WHERE source_id IN ($stalker)")
            db.execSQL("DELETE FROM vod_category_checks WHERE source_id IN ($stalker)")
            db.execSQL("DELETE FROM vod_category_totals WHERE source_id IN ($stalker)")
            db.execSQL("DELETE FROM vod_page_progress WHERE source_id IN ($stalker)")
        }
        if (oldVersion < 14) {
            // A prefix search can use this covering name index. Substring
            // matches remain available as a fallback; never rebuild media.
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_media_search_prefix ON media(source_id,kind,name COLLATE NOCASE)")
        }
        if (oldVersion < 15) {
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_media_parent ON media(source_id,kind,parent_id,name COLLATE NOCASE)")
        }
        if (oldVersion < 19) {
            // New sources must explicitly approve unencrypted HTTP. Preserve existing
            // saved source connectivity during upgrade because prior releases allowed HTTP.
            db.execSQL("ALTER TABLE sources ADD COLUMN allow_insecure_http INTEGER NOT NULL DEFAULT 0")
            db.execSQL("UPDATE sources SET allow_insecure_http=1 WHERE type IN ('XTREAM','STALKER') AND server LIKE 'http://%'")
            db.execSQL("UPDATE sources SET allow_insecure_http=1 WHERE type='M3U'")
        }
        if (oldVersion < 20) {
            db.execSQL("CREATE TABLE IF NOT EXISTS stalker_index_progress(source_id INTEGER NOT NULL,route_id TEXT NOT NULL,last_page INTEGER NOT NULL DEFAULT 0,last_signature TEXT NOT NULL DEFAULT '',repeat_count INTEGER NOT NULL DEFAULT 0,finished INTEGER NOT NULL DEFAULT 0,page_size INTEGER NOT NULL DEFAULT 0,PRIMARY KEY(source_id,route_id))")
            ensureColumn(db, "media", "provider_added_at", "INTEGER NOT NULL DEFAULT 0")
            ensureColumn(db, "scan_media", "provider_added_at", "INTEGER NOT NULL DEFAULT 0")
            createMediaSearchIndex(db)
            db.execSQL("INSERT INTO media_search(rowid,source_id,kind,uid,name) SELECT rowid,source_id,kind,uid,name FROM media")
        }
        if (oldVersion < 21) {
            ensureColumn(db, "stalker_index_progress", "page_size", "INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 22) {
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_media_kind_name ON media(kind,name COLLATE NOCASE)")
        }

        if (oldVersion < 18) {
            // Redirect handling is opt-out per source; legacy sources retain the
            // existing HTTP 3xx behaviour and gain HTML/JavaScript redirect support.
            db.execSQL("ALTER TABLE sources ADD COLUMN follow_redirects INTEGER NOT NULL DEFAULT 1")
        }
        if (oldVersion < 17) {
            // idx_media_search(name) served no query (every lookup is source/kind scoped)
            // and slowed bulk imports of large catalogues.
            db.execSQL("DROP INDEX IF EXISTS idx_media_search")
        }
        if (oldVersion < 16) {
            createScanMembershipTable(db)
            createScanLookupIndex(db)
            // Credentials live only in the encrypted source row; reconstruct
            // Xtream playback URLs from source + stream id at play time.
            db.execSQL("UPDATE media SET url='' WHERE source_id IN (SELECT id FROM sources WHERE type='XTREAM')")
            db.execSQL("UPDATE scan_media SET url='' WHERE source_id IN (SELECT id FROM sources WHERE type='XTREAM')")
            db.execSQL("DROP INDEX IF EXISTS idx_media_search_prefix")
            // Upgrade plaintext legacy playlist links without destroying the
            // source if a device's Keystore is temporarily unavailable.
            db.rawQuery("SELECT id,server FROM sources WHERE type='M3U'",null).use {cursor ->
                while(cursor.moveToNext()) {
                    val saved=cursor.getString(1).orEmpty()
                    if(saved.isBlank() || saved.startsWith("vault:"))continue
                    val sealed=runCatching {CredentialVault.encrypt(saved)}.getOrNull() ?: continue
                    db.execSQL("UPDATE sources SET server=? WHERE id=?",
                        arrayOf<Any>(sealed,cursor.getLong(0)))
                }
            }
        }
    }
    private fun ensureColumn(db: SQLiteDatabase, table: String, column: String, definition: String) {
        val exists = db.rawQuery("PRAGMA table_info($table)", null).use { cursor ->
            val nameIndex = cursor.getColumnIndex("name")
            var found = false
            while (cursor.moveToNext()) if (nameIndex >= 0 && cursor.getString(nameIndex) == column) found = true
            found
        }
        if (!exists) db.execSQL("ALTER TABLE $table ADD COLUMN $column $definition")
    }
    private fun createScanLookupIndex(db:SQLiteDatabase) {
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_scan_m3u_remap ON scan_media(session,source_id,kind,category_id,name COLLATE NOCASE)")
    }
    private fun createScanMembershipTable(db:SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS scan_media_memberships(
            session TEXT NOT NULL, source_id INTEGER NOT NULL, kind TEXT NOT NULL,
            uid TEXT NOT NULL, category_id TEXT NOT NULL, category_name TEXT NOT NULL DEFAULT '',
            PRIMARY KEY(session,source_id,kind,uid,category_id))""")
    }
    /** Media playback identity is unique; category memberships are many-to-many. */
    private fun createMediaSearchIndex(db:SQLiteDatabase) {
        // FTS4 is included in Android SQLite. Its rowid mirrors media.rowid, so
        // one token lookup returns the complete local index without a LIKE scan.
        db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS media_search USING fts4(source_id,kind,uid,name,tokenize=unicode61)")
    }
    private fun createMembershipTable(db:SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS media_category_memberships(source_id INTEGER NOT NULL,kind TEXT NOT NULL,uid TEXT NOT NULL,category_id TEXT NOT NULL,category_name TEXT NOT NULL DEFAULT '',PRIMARY KEY(source_id,kind,uid,category_id))")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_membership_browse ON media_category_memberships(source_id,kind,category_id,uid)")
    }
    private fun createRawVodDirectoryTable(db:SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS vod_raw_directory(source_id INTEGER NOT NULL,route_id TEXT NOT NULL,name TEXT NOT NULL,PRIMARY KEY(source_id,route_id))")
    }
    fun rawVodDirectory(sourceId:Long):List<Category> = readableDatabase.rawQuery(
        "SELECT route_id,name FROM vod_raw_directory WHERE source_id=? ORDER BY name COLLATE NOCASE",
        arrayOf(sourceId.toString())).use { c -> buildList {
            while(c.moveToNext())add(Category(c.getString(0),c.getString(1),Kind.MOVIE))
        } }
    fun putRawVodDirectory(sourceId:Long,categories:List<Category>) {
        // An empty/failed directory response is inconclusive: preserve the last
        // known directory. A non-empty response is authoritative for this source
        // generation and prunes removed category routes/checkpoints atomically.
        if(categories.isEmpty())return
        val db=writableDatabase
        db.beginTransaction()
        try {
            db.execSQL("CREATE TEMP TABLE IF NOT EXISTS incoming_vod_routes(route_id TEXT PRIMARY KEY)")
            db.delete("incoming_vod_routes",null,null)
            categories.distinctBy {it.id}.forEach {cat ->
                db.insertWithOnConflict("incoming_vod_routes",null,ContentValues().apply {put("route_id",cat.id)},SQLiteDatabase.CONFLICT_IGNORE)
            }
            categories.distinctBy {it.id}.forEach {cat -> db.insertWithOnConflict("vod_raw_directory",null,ContentValues().apply {
                put("source_id",sourceId);put("route_id",cat.id);put("name",cat.name)
            },SQLiteDatabase.CONFLICT_REPLACE) }
            db.delete("vod_raw_directory","source_id=? AND route_id NOT IN (SELECT route_id FROM incoming_vod_routes)",arrayOf(sourceId.toString()))
            // Movies/Series directory only: the Live TV genre list shares this table and must survive.
            db.delete("vod_categories","source_id=? AND kind<>'LIVE' AND id NOT IN (SELECT route_id FROM incoming_vod_routes)",arrayOf(sourceId.toString()))
            db.delete("vod_category_checks","source_id=? AND route_id NOT IN (SELECT route_id FROM incoming_vod_routes)",arrayOf(sourceId.toString()))
            db.delete("vod_page_progress","source_id=? AND category_id NOT IN ('0','*') AND category_id NOT IN (SELECT route_id FROM incoming_vod_routes)",arrayOf(sourceId.toString()))
            db.delete("stalker_index_progress","source_id=? AND route_id NOT IN (SELECT route_id FROM incoming_vod_routes)",arrayOf(sourceId.toString()))
            db.delete("vod_category_totals","source_id=? AND category_id NOT IN ('0','*') AND module||'::'||category_id NOT IN (SELECT route_id FROM incoming_vod_routes)",arrayOf(sourceId.toString()))
            db.delete("media_category_memberships","source_id=? AND category_id NOT IN (SELECT route_id FROM incoming_vod_routes)",arrayOf(sourceId.toString()))
            db.delete("incoming_vod_routes",null,null)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    private fun createEpgTables(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS epg_programs(source_id INTEGER NOT NULL,channel_id TEXT NOT NULL,start_ms INTEGER NOT NULL,end_ms INTEGER NOT NULL,title TEXT NOT NULL,description TEXT NOT NULL DEFAULT '',PRIMARY KEY(source_id,channel_id,start_ms))")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_epg_upcoming ON epg_programs(source_id,channel_id,end_ms)")
        db.execSQL("CREATE TABLE IF NOT EXISTS epg_checks(source_id INTEGER NOT NULL,channel_id TEXT NOT NULL,checked_ms INTEGER NOT NULL,PRIMARY KEY(source_id,channel_id))")
    }
    /** Returns cached programmes, keeping the database query small on channel focus. */
    fun epg(sourceId: Long,channelId: String,now: Long=System.currentTimeMillis()):List<EpgProgram> = readableDatabase.rawQuery(
        "SELECT start_ms,end_ms,title,description FROM epg_programs WHERE source_id=? AND channel_id=? AND end_ms>? ORDER BY start_ms LIMIT 24",
        arrayOf(sourceId.toString(),channelId,(now-5*60_000L).toString())).use { cursor ->
        buildList {while(cursor.moveToNext()) add(EpgProgram(channelId,cursor.getLong(0),cursor.getLong(1),cursor.getString(2),cursor.getString(3) ?: ""))}
    }
    /** Programmes overlapping [fromMs, toMs), for the guide grid. */
    fun epgWindow(sourceId:Long,channelId:String,fromMs:Long,toMs:Long):List<EpgProgram> = readableDatabase.rawQuery(
        "SELECT start_ms,end_ms,title,description FROM epg_programs WHERE source_id=? AND channel_id=? AND end_ms>? AND start_ms<? ORDER BY start_ms LIMIT 160",
        arrayOf(sourceId.toString(),channelId,fromMs.toString(),toMs.toString())
    ).use { c -> buildList { while(c.moveToNext()) add(EpgProgram(channelId,c.getLong(0),c.getLong(1),c.getString(2).orEmpty(),c.getString(3).orEmpty())) } }
    /** Programmes from [fromMs] onwards, past included (for catch-up lists). */
    fun epgRange(sourceId:Long,channelId:String,fromMs:Long):List<EpgProgram> = readableDatabase.rawQuery(
        "SELECT start_ms,end_ms,title,description FROM epg_programs WHERE source_id=? AND channel_id=? AND end_ms>? ORDER BY start_ms LIMIT 400",
        arrayOf(sourceId.toString(),channelId,fromMs.toString())
    ).use { c -> buildList { while(c.moveToNext()) add(EpgProgram(channelId,c.getLong(0),c.getLong(1),c.getString(2).orEmpty(),c.getString(3).orEmpty())) } }

    fun epgFresh(sourceId:Long,channelId:String,now:Long=System.currentTimeMillis()):Boolean = readableDatabase.rawQuery(
        "SELECT checked_ms FROM epg_checks WHERE source_id=? AND channel_id=?",
        arrayOf(sourceId.toString(),channelId)).use {c->c.moveToFirst() && now-c.getLong(0) in 0..600_000L}
    fun replaceEpg(sourceId:Long,channelId:String,items:List<EpgProgram>,checkedAt:Long=System.currentTimeMillis()) {
        val sql=writableDatabase
        sql.beginTransaction()
        try {
            sql.delete("epg_programs","source_id=? AND channel_id=?",arrayOf(sourceId.toString(),channelId))
            items.filter {it.endMs>checkedAt-300_000L}.take(150).forEach {p ->
                sql.insertWithOnConflict("epg_programs",null,ContentValues().apply {
                    put("source_id",sourceId);put("channel_id",channelId);put("start_ms",p.startMs)
                    put("end_ms",p.endMs);put("title",p.title);put("description",p.description)
                },SQLiteDatabase.CONFLICT_REPLACE)
            }
            sql.insertWithOnConflict("epg_checks",null,ContentValues().apply {
                put("source_id",sourceId);put("channel_id",channelId);put("checked_ms",checkedAt)
            },SQLiteDatabase.CONFLICT_REPLACE)
            sql.setTransactionSuccessful()
        } finally {sql.endTransaction()}
    }
    /** Atomic XMLTV refresh: replace only after a complete, parsed feed is available. */
    fun replaceEpgFeed(sourceId:Long,entries:List<EpgProgram>) {
        val db=writableDatabase
        db.beginTransaction()
        try {
            db.delete("epg_programs","source_id=?",arrayOf(sourceId.toString()))
            db.delete("epg_checks","source_id=?",arrayOf(sourceId.toString()))
            entries.forEach {p ->
                db.insertWithOnConflict("epg_programs",null,ContentValues().apply {
                    put("source_id",sourceId);put("channel_id",p.channelId);put("start_ms",p.startMs)
                    put("end_ms",p.endMs);put("title",p.title);put("description",p.description)
                },SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {db.endTransaction()}
    }
    fun epgProgramTotal():Long = runCatching { android.database.DatabaseUtils.queryNumEntries(readableDatabase,"epg_programs") }.getOrDefault(0L)
    fun clearAllEpg() {
        writableDatabase.delete("epg_programs",null,null)
        writableDatabase.delete("epg_checks",null,null)
    }
    data class StalkerIndexProgress(val page:Int,val signature:String,val repeatCount:Int,val finished:Boolean,val pageSize:Int=0)
    fun stalkerIndexProgress(sourceId:Long,route:String):StalkerIndexProgress? = readableDatabase.rawQuery(
        "SELECT last_page,last_signature,repeat_count,finished,page_size FROM stalker_index_progress WHERE source_id=? AND route_id=?",
        arrayOf(sourceId.toString(),route)).use { c ->
        if(c.moveToFirst()) StalkerIndexProgress(c.getInt(0),c.getString(1).orEmpty(),c.getInt(2),c.getInt(3)!=0,c.getInt(4)) else null
    }
    fun putStalkerIndexProgress(sourceId:Long,route:String,page:Int,signature:String,repeatCount:Int,finished:Boolean,pageSize:Int=0) {
        val sql=writableDatabase
        sql.beginTransaction()
        try {
            val previous=stalkerIndexProgress(sourceId,route)
            if(previous==null || page>=previous.page) {
                sql.insertWithOnConflict("stalker_index_progress",null,ContentValues().apply {
                    put("source_id",sourceId);put("route_id",route);put("last_page",page)
                    put("last_signature",signature);put("repeat_count",repeatCount);put("finished",if(finished)1 else 0)
                    put("page_size",pageSize.takeIf {it>0} ?: previous?.pageSize ?: 0)
                },SQLiteDatabase.CONFLICT_REPLACE)
            }
            sql.setTransactionSuccessful()
        } finally {sql.endTransaction()}
    }
    data class VodPageProgress(val page:Int,val finished:Boolean)
    fun vodPageProgress(sourceId:Long,kind:Kind,category:String):VodPageProgress? = readableDatabase.rawQuery(
        "SELECT last_page,finished FROM vod_page_progress WHERE source_id=? AND kind=? AND category_id=?",
        arrayOf(sourceId.toString(),kind.name,category)).use {cursor ->
        if(cursor.moveToFirst())VodPageProgress(cursor.getInt(0),cursor.getInt(1)!=0) else null
    }
    /** Only pages committed in provider order advance the durable cursor.
     * The cursor is a speed optimization; an interrupted write at worst
     * repeats a page next time, never silently skips unread provider pages.
     */
    /** Read all per-category cursors with one SQLite query for a deep-scroll sweep. */
    fun vodPageProgressMap(sourceId:Long,kind:Kind):Map<String,VodPageProgress> = readableDatabase.rawQuery(
        "SELECT category_id,last_page,finished FROM vod_page_progress WHERE source_id=? AND kind=?",
        arrayOf(sourceId.toString(),kind.name)).use { cursor ->
        buildMap {
            while(cursor.moveToNext())put(cursor.getString(0),
                VodPageProgress(cursor.getInt(1),cursor.getInt(2)!=0))
        }
    }
    fun putVodPageProgress(sourceId:Long,kind:Kind,category:String,page:Int,finished:Boolean) {
        val database=writableDatabase
        database.beginTransaction()
        try {
            val previous=vodPageProgress(sourceId,kind,category)?.page ?: 0
            if(page>=previous)database.insertWithOnConflict("vod_page_progress",null,ContentValues().apply {
                put("source_id",sourceId);put("kind",kind.name);put("category_id",category)
                put("last_page",page);put("finished",if(finished)1 else 0)
            },SQLiteDatabase.CONFLICT_REPLACE)
            database.setTransactionSuccessful()
        } finally {database.endTransaction()}
    }
    /** A user/OS-requested refresh must re-read first-page counts instead of
     * reusing yesterday's verified markers. Keep existing titles/categories
     * visible while the provider is contacted; no destructive catalogue scan.
     */
    fun invalidateStalkerVodVerification(sourceId:Long) {
        val sql=writableDatabase
        sql.beginTransaction()
        try {
            val id=arrayOf(sourceId.toString())
            sql.delete("vod_category_checks","source_id=?",id)
            sql.delete("vod_page_progress","source_id=?",id)
            sql.delete("stalker_index_progress","source_id=?",id)
            // Totals are kept: the refresh overwrites them, and a failed refresh must
            // not leave the source with no counts (removed categories drop out anyway).
            sql.setTransactionSuccessful()
        } finally {sql.endTransaction()}
    }

    /** First-page verification checkpoints, not a full-catalog scan. A sampled
     * route need not be sampled again after the app restarts. */
    fun checkedVodRoutes(sourceId:Long):Set<String> = readableDatabase.rawQuery(
        "SELECT route_id FROM vod_category_checks WHERE source_id=?",
        arrayOf(sourceId.toString())).use {c->buildSet {while(c.moveToNext())add(c.getString(0))}}
    fun markVodRouteChecked(sourceId:Long,route:String) {
        writableDatabase.insertWithOnConflict("vod_category_checks",null,ContentValues().apply {
            put("source_id",sourceId);put("route_id",route)
        },SQLiteDatabase.CONFLICT_IGNORE)
    }
    fun putVodCategoryTotal(sourceId:Long,module:String,category:String,total:Int,kindHint:Kind?) {
        if(total<=0)return
        writableDatabase.insertWithOnConflict("vod_category_totals",null,ContentValues().apply {
            put("source_id",sourceId);put("module",module);put("category_id",category);put("total",total)
            put("kind_hint",kindHint?.name.orEmpty())
        },SQLiteDatabase.CONFLICT_REPLACE)
    }
    fun categoryTotalSummary(sourceId:Long):Pair<Long,Long> = approximateVodTotals(sourceId)

    /** A sample can confirm or correct a category's type without invalidating
     * other module routes. Mixed samples publish a row in both sections. */
    fun classifyVodCategory(sourceId:Long,route:Category,entries:List<MediaEntry>,total:Int) {
        // A category can contain Series only on later pages even when its
        // first page contains Movies. Never remove an already observed kind
        // merely because a subsequent refresh sampled a different page.
        val observedBefore=readableDatabase.rawQuery(
            "SELECT DISTINCT kind FROM media_category_memberships WHERE source_id=? AND category_id=?",
            arrayOf(sourceId.toString(),route.id)).use {cursor -> buildSet<Kind> {
            while(cursor.moveToNext())runCatching {Kind.valueOf(cursor.getString(0))}
                .getOrNull()?.takeIf {it!=Kind.LIVE}?.let(::add)
        }}
        val kinds=(entries.map {it.kind}.filter {it!=Kind.LIVE}+observedBefore).toSet()
        if(kinds.isEmpty() && total>0)return // Inconclusive; keep route retryable.
        val (module,raw)=com.techgorb.iptv.nativeapp.provider.StalkerVodRoute.decode(route.id)
        // Estimate membership totals using the predominant first-page kind,
        // as the old v65 category index did. This is NOT a unique-title count:
        // mixed categories and overlapping genres remain labeled estimates.
        val movieSamples=entries.count {it.kind==Kind.MOVIE}
        val seriesSamples=entries.count {it.kind==Kind.SERIES}
        val dominantKind=CatalogCountPolicy.dominantSampleKind(movieSamples,seriesSamples)
        val db=writableDatabase
        db.beginTransaction()
        try {
            db.delete("vod_categories","source_id=? AND kind<>'LIVE' AND id=?",arrayOf(sourceId.toString(),route.id))
            for(kind in kinds) db.insertWithOnConflict("vod_categories",null,ContentValues().apply {
                put("source_id",sourceId);put("kind",kind.name);put("id",route.id);put("name",route.name)
            },SQLiteDatabase.CONFLICT_REPLACE)
            if(module!=null && total>0)db.insertWithOnConflict("vod_category_totals",null,ContentValues().apply {
                put("source_id",sourceId);put("module",module);put("category_id",raw)
                put("total",total);put("kind_hint",dominantKind?.name.orEmpty())
            },SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
        } finally {db.endTransaction()}
    }

    /** Provider category totals are memberships, not unique media records.
     * Prefer a dedicated module's category directory when it exists; otherwise
     * use the mixed VOD directory. Never add the same provider's VOD/movie/series
     * module totals together, because those routes can expose the same catalogue.
     */
    fun approximateVodTotals(sourceId:Long):Pair<Long,Long> {
        fun sum(module:String,kind:Kind):Long = readableDatabase.rawQuery(
            "SELECT COALESCE(SUM(total),0) FROM vod_category_totals WHERE source_id=? AND module=? " +
                "AND category_id NOT IN ('0','*') AND kind_hint=?",
            arrayOf(sourceId.toString(),module,kind.name)).use {c->c.moveToFirst();c.getLong(0)}
        fun has(module:String):Boolean = readableDatabase.rawQuery(
            "SELECT 1 FROM vod_category_totals WHERE source_id=? AND module=? AND category_id NOT IN ('0','*') LIMIT 1",
            arrayOf(sourceId.toString(),module)).use {it.moveToFirst()}
        val movieModule=if(has("movie"))"movie" else "vod"
        val seriesModule=if(has("series"))"series" else "vod"
        return sum(movieModule,Kind.MOVIE) to sum(seriesModule,Kind.SERIES)
    }
    /** Server-declared module totals; never derived from cached row counts.
     * Prefer the provider's All (category=0) record, which avoids double-counting
     * titles appearing under several categories. If All is unavailable, report
     * summed category totals only as an estimate (categories can overlap).
     * Some Stalker portals put shows inside the VOD module; callers MUST label
     * that total as VOD-module entries, not assert it is exclusively Movies.
     */
    data class ProviderVodTotals(
        val vod:Long?, val series:Long?,
        val vodEstimated:Boolean=false, val seriesEstimated:Boolean=false,
        val movie:Long?=null, val movieEstimated:Boolean=false
    )
    fun providerVodTotals(sourceId:Long):ProviderVodTotals {
        fun read(module:String):Pair<Long?,Boolean> {
            val rows=readableDatabase.rawQuery(
                "SELECT category_id,total FROM vod_category_totals WHERE source_id=? AND module=?",
                arrayOf(sourceId.toString(),module)).use {cursor ->
                buildList {while(cursor.moveToNext())add(cursor.getString(0) to cursor.getLong(1))}
            }
            // "0" and "*" can both be stored (setup header, category check of the All
            // route); the larger one is the real All total.
            val all=rows.filter {it.first=="0" || it.first=="*"}.maxByOrNull {it.second}
            if(all!=null)return all.second to false
            if(rows.isEmpty())return null to false
            return rows.sumOf {it.second} to true
        }
        val vod=read("vod")
        val rawRoutes=rawVodDirectory(sourceId).map { it.id }.toSet()
        fun dedicatedIsIndependent(module:String, moduleTotal:Long?):Boolean {
            if(moduleTotal==null)return false
            // A dedicated All endpoint is only exact when the provider exposes
            // a separate route directory, or its header is demonstrably not the
            // same mixed VOD total. Some portals alias every module to vod/all.
            val hasOwnRoutes=rawRoutes.any {it.startsWith("$module::")}
            return ProviderTotalsPolicy.isIndependentDedicatedTotal(hasOwnRoutes,vod.first,moduleTotal)
        }
        val series=read("series")
        val movie=read("movie")
        val exactSeries=series.first.takeIf { !series.second && dedicatedIsIndependent("series",it) }
        val exactMovie=movie.first.takeIf { !movie.second && dedicatedIsIndependent("movie",it) }
        return ProviderVodTotals(vod.first,exactSeries,vod.second,series.second,
            exactMovie,movie.second)
    }
    /** Replace only a non-empty Stalker Live genre directory; an empty or
     * failed provider response must not erase the last known category names. */
    fun putLiveCategories(sourceId:Long,categories:List<Category>) {
        if(categories.isEmpty())return
        val db=writableDatabase
        db.beginTransaction()
        try {
            db.delete("vod_categories","source_id=? AND kind=?",arrayOf(sourceId.toString(),Kind.LIVE.name))
            categories.distinctBy {it.id}.forEach {category ->
                db.insertWithOnConflict("vod_categories",null,ContentValues().apply {
                    put("source_id",sourceId);put("kind",Kind.LIVE.name);put("id",category.id);put("name",category.name)
                },SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {db.endTransaction()}
    }
    fun putVodCategories(sourceId:Long, kind:Kind, categories:List<Category>) {
        if (categories.isEmpty()) return
        val db=writableDatabase
        db.beginTransaction()
        try {
            categories.forEach { c ->
                db.insertWithOnConflict("vod_categories",null,ContentValues().apply {
                    put("source_id",sourceId);put("kind",kind.name);put("id",c.id);put("name",c.name)
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {db.endTransaction()}
    }
    /** Cache labels from title rows only when the portal has not already
     * provided a label. Never overwrite authoritative Series category names
     * with a same-numbered category from the mixed VOD module. */
    fun putVodCategoriesIfMissing(sourceId:Long,kind:Kind,categories:List<Category>) {
        if(categories.isEmpty())return
        val db=writableDatabase
        db.beginTransaction()
        try {
            categories.forEach {c ->
                db.insertWithOnConflict("vod_categories",null,ContentValues().apply {
                    put("source_id",sourceId);put("kind",kind.name);put("id",c.id);put("name",c.name)
                },SQLiteDatabase.CONFLICT_IGNORE)
            }
            db.setTransactionSuccessful()
        } finally {db.endTransaction()}
    }
    fun vodCategories(sourceId:Long,kind:Kind):List<Category> = readableDatabase.rawQuery(
        "SELECT id,name FROM vod_categories WHERE source_id=? AND kind=? ORDER BY name COLLATE NOCASE",
        arrayOf(sourceId.toString(),kind.name)).use { c ->
        buildList { while(c.moveToNext()) add(Category(c.getString(0),c.getString(1),kind)) }
    }
    fun saveSource(s: Source): Long {
        val v = ContentValues().apply {
            put("name", s.name); put("type", s.type.name);
            put("server", if(s.type==SourceType.M3U)CredentialVault.encrypt(s.server) else s.server)
            put("username", s.username); put("password", CredentialVault.encrypt(s.password)); put("mac", s.mac); put("m3u_mode", s.m3uMode); put("follow_redirects", if(s.followRedirects) 1 else 0); put("allow_insecure_http", if(s.allowInsecureHttp) 1 else 0)
        }
        val id=writableDatabase.insertOrThrow("sources", null, v)
        invalidateSource(id)
        XtreamM3uApiCapability.clearCapability(appContext, id)
        StalkerProvider.forget(id)
        return id
    }
    /** Edit an existing source rather than inserting a duplicate. Never touch its catalog here. */
    fun updateSource(s: Source) {
        require(s.id > 0) { "Missing source ID" }
        val v = ContentValues().apply {
            put("name", s.name); put("type", s.type.name);
            put("server", if(s.type==SourceType.M3U)CredentialVault.encrypt(s.server) else s.server)
            put("username", s.username); put("password", CredentialVault.encrypt(s.password))
            put("mac", s.mac); put("m3u_mode", s.m3uMode); put("follow_redirects", if(s.followRedirects) 1 else 0); put("allow_insecure_http", if(s.allowInsecureHttp) 1 else 0)
        }
        if (writableDatabase.update("sources", v, "id=?", arrayOf(s.id.toString())) != 1) {
            throw IllegalStateException("Saved source not found; no changes were made")
        }
        invalidateSource(s.id)
        XtreamM3uApiCapability.clearCapability(appContext, s.id)
        StalkerProvider.forget(s.id)
    }
    fun sources():List<Source> = sourceListCache ?: readableDatabase.rawQuery(
        "SELECT id,name,type,server,username,password,mac,m3u_mode,follow_redirects,allow_insecure_http FROM sources ORDER BY id",null
    ).use {c -> buildList {while(c.moveToNext())add(sourceRow(c))} }.also { sourceListCache = it }
    fun epgProgramCount(sourceId:Long):Int = runCatching {
        DatabaseUtils.queryNumEntries(readableDatabase,"epg_programs","source_id=?",arrayOf(sourceId.toString())).toInt()
    }.getOrDefault(0)

    /** Titles of one source+kind (for learning provider labels). */
    fun mediaNames(sourceId:Long,kind:Kind,limit:Int):List<String> = readableDatabase.rawQuery(
        "SELECT name FROM media WHERE source_id=? AND kind=? LIMIT ?", arrayOf(sourceId.toString(),kind.name,limit.toString())
    ).use { c -> buildList { while(c.moveToNext()) add(c.getString(0).orEmpty()) } }

    fun source(id:Long):Source? = decodedSourceCache[id] ?: readableDatabase.rawQuery(
        "SELECT id,name,type,server,username,password,mac,m3u_mode,follow_redirects,allow_insecure_http FROM sources WHERE id=? LIMIT 1",
        arrayOf(id.toString())
    ).use {c -> if(c.moveToFirst())sourceRow(c) else null}
    /**
     * Post-update repair (see UpdateRepair): removes leftovers older builds may have
     * written. Never touches sources, favourites, history, downloads or settings.
     */
    fun repairAfterUpdate():String {
        val db=writableDatabase
        val before=runCatching { DatabaseUtils.queryNumEntries(db,"media_search") }.getOrDefault(-1L)
        deleteOrphanSearchRows(db)
        val after=runCatching { DatabaseUtils.queryNumEntries(db,"media_search") }.getOrDefault(-1L)
        // Unfinished catalogue scans from the old version (nothing is scanning at launch).
        // Never while a refresh is importing: that would wipe its half-built copy.
        val staged=if(CatalogRefreshQueue.lock.isLocked) 0L else runCatching { DatabaseUtils.queryNumEntries(db,"scan_media") }.getOrDefault(0L)
        if(staged>0L) clearStagedScans()
        return "orphanSearchRows=${(before-after).coerceAtLeast(0)} staleScanRows=$staged"
    }

    /** Share of a type's titles held by these sources (counts kept for a minute). */
    private fun chosenShare(sourceIds:List<Long>,kind:Kind):Double {
        val now=System.currentTimeMillis()
        fun countOf(id:Long):Long = typeCounts["$id:${kind.name}"]?.takeIf { now-it.second<60_000L }?.first
            ?: runCatching { countBrowseTitles(id,kind) }.getOrDefault(0L).also { typeCounts["$id:${kind.name}"]=it to now }
        val all=runCatching { readableDatabase.rawQuery("SELECT id FROM sources",null).use { c -> buildList { while(c.moveToNext()) add(c.getLong(0)) } } }
            .getOrDefault(emptyList())
        val total=all.sumOf { countOf(it) }
        if(total<=0L) return 1.0
        return sourceIds.distinct().sumOf { countOf(it) }.toDouble()/total
    }

    /** Screen reads slower than 400 ms go to the app log, to tell a slow app from a slow portal. */
    private fun slowRead(what:String,details:String,started:Long) {
        val took=System.currentTimeMillis()-started
        if(took>400L) AppLog.record(appContext,"DB","SLOW_READ","what=$what tookMs=$took refreshing=${CatalogRefreshQueue.lock.isLocked} $details")
    }

    fun clearStagedScans() {
        val db=writableDatabase
        runCatching { db.execSQL("DELETE FROM scan_media") }
        runCatching { db.execSQL("DELETE FROM scan_media_memberships") }
    }

    /** After a refresh: when over 150 MB of the file is empty space (deleted rows), rebuild it
     *  smaller. Only while nothing is playing; skipped if the device lacks room for the copy. */
    fun compactIfBloated(context: Context) {
        if(PlaybackActivity.watching) return
        runCatching {
            val db=writableDatabase
            fun pragma(name:String)=db.rawQuery("PRAGMA $name",null).use { c -> if(c.moveToFirst()) c.getLong(0) else 0L }
            val pageSize=pragma("page_size"); val free=pragma("freelist_count")*pageSize; val total=pragma("page_count")*pageSize
            if(free<150L*1024*1024) return
            val room=context.getDatabasePath("iptv_native.db").parentFile?.usableSpace ?: 0L
            if(room<total*2) { AppLog.record(context,"APP","DB_COMPACT_SKIPPED","freeMb=${free/1048576} totalMb=${total/1048576} roomMb=${room/1048576}"); return }
            val started=System.currentTimeMillis()
            db.execSQL("VACUUM")
            runCatching { db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)",null).use { it.moveToFirst() } }
            AppLog.record(context,"APP","DB_COMPACTED","beforeMb=${total/1048576} afterMb=${pragma("page_count")*pageSize/1048576} tookSec=${(System.currentTimeMillis()-started)/1000}")
        }.onFailure { AppLog.recordError(context,"APP","DB_COMPACT_FAILED",it) }
    }

    /** Keeps the search index complete and compact. [repair] also adds any title missing from
     *  it and removes rows of deleted titles (once after each app update); compacting merges the
     *  index's pieces, which every refresh adds to. Logged as SEARCH_INDEX. */
    fun maintainSearchIndex(repair:Boolean) {
        val started=System.currentTimeMillis()
        val db=writableDatabase
        var added=0L; var removed=0L
        fun segments()=runCatching { DatabaseUtils.queryNumEntries(db,"media_search_segdir") }.getOrDefault(-1L)
        val before=segments()
        // "Newly added" rows read this instead of sorting every title (2-28 s on big libraries).
        // Built here, in the background, not in the upgrade, which runs on whichever screen opens first.
        if(repair) db.execSQL("CREATE INDEX IF NOT EXISTS idx_media_added ON media(source_id,kind,provider_added_at)")
        // Repair only when the counts disagree: comparing every title with the index took 21 s
        // after an update and slowed every screen while the update's refresh was running.
        val needsRepair=repair && runCatching {
            DatabaseUtils.longForQuery(db,"SELECT COUNT(*) FROM media",null) !=
                DatabaseUtils.longForQuery(db,"SELECT COUNT(*) FROM media_search_docsize",null)
        }.getOrDefault(true)
        // Repair mode merges only a badly split index; the merge after each refresh does the rest.
        if(repair && !needsRepair && before in 0..20) {
            AppLog.record(appContext,"DB","SEARCH_INDEX","repair=true skipped=counts_match segments=$before tookMs=${System.currentTimeMillis()-started}")
            return
        }
        db.beginTransaction()
        try {
            if(needsRepair) {
                removed=db.compileStatement("DELETE FROM media_search WHERE rowid NOT IN (SELECT rowid FROM media)").use { it.executeUpdateDelete().toLong() }
                added=db.compileStatement("INSERT INTO media_search(rowid,source_id,kind,uid,name) SELECT m.rowid,m.source_id,m.kind,m.uid,m.name FROM media m WHERE NOT EXISTS (SELECT 1 FROM media_search f WHERE f.rowid=m.rowid)").use { it.executeUpdateDelete().toLong() }
            }
            db.execSQL("INSERT INTO media_search(media_search) VALUES('optimize')")
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        AppLog.record(appContext,"DB","SEARCH_INDEX","repair=$repair added=$added removed=$removed segments=$before->${segments()} tookMs=${System.currentTimeMillis()-started}")
    }
    /** Search-index rows whose media row no longer exists (left by older builds). */
    private fun deleteOrphanSearchRows(db:SQLiteDatabase) {
        runCatching { db.execSQL("DELETE FROM media_search WHERE rowid NOT IN (SELECT rowid FROM media)") }
    }
    /** Delete a source: it leaves the list at once (its row, favourites and background jobs go
     *  first, which is instant); its channels, titles, guide and search entries are then cleared
     *  in the background, and the clean-up resumes after a restart if the app was closed. Ids
     *  are never reused (AUTOINCREMENT), so the late clean-up can't touch a new source. */
    fun removeSource(id: Long) {
        StalkerCatalogIndexWorker.cancel(appContext,id)
        StalkerProvider.forget(id)
        val db=writableDatabase
        db.beginTransaction()
        try {
            db.delete("favorites", "source_id=?", arrayOf(id.toString()))
            db.delete("sources", "id=?", arrayOf(id.toString()))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        val prefs=appContext.getSharedPreferences(CLEANUP_PREFS, Context.MODE_PRIVATE)
        prefs.edit().putStringSet(CLEANUP_KEY, (prefs.getStringSet(CLEANUP_KEY, emptySet()).orEmpty() + id.toString())).commit()
        invalidateSource(id)
        XtreamM3uApiCapability.clearCapability(appContext, id)
        cleanupDeletedSources()
    }

    fun cleanupDeletedSources() = resumeSourceCleanup(appContext)

    /** Clears what deleted sources left behind, one table at a time (on the clean-up thread,
     *  with its own database connection, so a screen closing its connection can't stop it). */
    private fun runSourceCleanup() {
        val prefs=appContext.getSharedPreferences(CLEANUP_PREFS, Context.MODE_PRIVATE)
        prefs.getStringSet(CLEANUP_KEY, emptySet()).orEmpty().forEach { raw ->
            val id=raw.toLongOrNull()
            val ok=id == null || runCatching {
                if (sourceExists(id)) return@runCatching   // never clear a source that is still there
                val db=writableDatabase
                val arg=arrayOf(id.toString())
                db.execSQL("DELETE FROM media_search WHERE rowid IN (SELECT rowid FROM media WHERE source_id=?)", arrayOf<Any>(id))
                listOf("media","media_category_memberships","vod_categories","vod_raw_directory","vod_category_totals",
                    "vod_page_progress","stalker_index_progress","scan_media","scan_media_memberships",
                    "epg_programs","epg_checks","vod_category_checks").forEach { table ->
                    runCatching { db.delete(table, "source_id=?", arg) }
                }
            }.isSuccess
            if (ok) prefs.edit().putStringSet(CLEANUP_KEY, prefs.getStringSet(CLEANUP_KEY, emptySet()).orEmpty() - raw).commit()
        }
    }

    private fun sourceExists(id: Long): Boolean = readableDatabase.rawQuery("SELECT 1 FROM sources WHERE id=?", arrayOf(id.toString())).use { it.moveToFirst() }

    fun putMedia(items:List<MediaEntry>)=writeMedia("media",items,null)
    fun putScanMedia(session:String,items:List<MediaEntry>)=writeMedia("scan_media",items,session)
    private fun writeMedia(table:String,items:List<MediaEntry>,session:String?) {
        if(items.isEmpty())return
        val db=writableDatabase;db.beginTransaction()
        val sessionCol=if(session!=null)"session," else ""
        val sessionQ=if(session!=null)"?," else ""
        // Update existing rows in place rather than INSERT OR REPLACE. REPLACE
        // deletes and re-inserts the row, changing rowid and shifting OFFSET-based
        // mobile-library pages whenever a title is seen in another category.
        val whereSession=if(session!=null)"session=? AND " else ""
        val update=db.compileStatement("UPDATE $table SET id=?,category_id=?,category_name=?,name=?,url=?,artwork=?,extension=?,parent_id=?,subtitle=?,stalker_meta=?,epg_id=?,provider_added_at=CASE WHEN ?>0 THEN ? ELSE provider_added_at END WHERE ${whereSession}source_id=? AND kind=? AND uid=?")
        val insert=db.compileStatement("INSERT INTO $table($sessionCol source_id,id,kind,category_id,category_name,name,url,artwork,extension,parent_id,subtitle,stalker_meta,epg_id,uid,provider_added_at) VALUES($sessionQ ?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")
        val memberTable=if(session==null)"media_category_memberships" else "scan_media_memberships"
        val member=db.compileStatement("INSERT OR IGNORE INTO $memberTable($sessionCol source_id,kind,uid,category_id,category_name) VALUES($sessionQ ?,?,?,?,?)")
        try {
            // Titles fetched before their category list carry a stand-in name ("Group 13"): save
            // the real one when this device already knows it (the Kids filter and menus read it).
            val realNames=HashMap<String,Map<String,String>>()
            fun realName(m:MediaEntry):String {
                if(!isStandInName(Category(m.categoryId,m.categoryName,m.kind)))return m.categoryName
                val names=realNames.getOrPut("${m.sourceId}:${m.kind}") { knownCategoryNames(db,m.sourceId,m.kind) }
                return names[m.categoryId] ?: m.categoryName
            }
            items.map { m -> if(isStandInName(Category(m.categoryId,m.categoryName,m.kind))) m.copy(categoryName=realName(m)) else m }.forEach { m ->
                update.clearBindings()
                var u=1
                update.bindString(u++,m.id);update.bindString(u++,m.categoryId);update.bindString(u++,m.categoryName)
                update.bindString(u++,m.name);update.bindString(u++,m.url);update.bindString(u++,m.artwork)
                update.bindString(u++,m.extension);update.bindString(u++,m.parentId);update.bindString(u++,m.subtitle)
                update.bindString(u++,m.stalkerMeta);update.bindString(u++,m.epgId)
                update.bindLong(u++,m.providerAddedAt);update.bindLong(u++,m.providerAddedAt)
                if(session!=null)update.bindString(u++,session)
                update.bindLong(u++,m.sourceId);update.bindString(u++,m.kind.name);update.bindString(u,m.uid)
                if(update.executeUpdateDelete()==0) {
                    insert.clearBindings()
                    var i=1
                    if(session!=null)insert.bindString(i++,session)
                    insert.bindLong(i++,m.sourceId);insert.bindString(i++,m.id);insert.bindString(i++,m.kind.name)
                    insert.bindString(i++,m.categoryId);insert.bindString(i++,m.categoryName)
                    insert.bindString(i++,m.name);insert.bindString(i++,m.url);insert.bindString(i++,m.artwork)
                    insert.bindString(i++,m.extension);insert.bindString(i++,m.parentId);insert.bindString(i++,m.subtitle)
                    insert.bindString(i++,m.stalkerMeta);insert.bindString(i++,m.epgId);insert.bindString(i++,m.uid)
                    insert.bindLong(i,m.providerAddedAt)
                    insert.executeInsert()
                }
                (listOf(m.categoryId)+m.extraCategoryIds).distinct().forEach {cat ->
                    if(cat.isNotBlank() && cat!="0" && cat!="*") {
                        member.clearBindings()
                        var j=1
                        if(session!=null)member.bindString(j++,session)
                        member.bindLong(j++,m.sourceId);member.bindString(j++,m.kind.name);member.bindString(j++,m.uid)
                        member.bindString(j++,cat);member.bindString(j,if(cat==m.categoryId)m.categoryName else "")
                        member.executeInsert()
                    }
                }
            }
            if(table=="media") {
                val ftsDelete=db.compileStatement("DELETE FROM media_search WHERE rowid=(SELECT rowid FROM media WHERE source_id=? AND kind=? AND uid=? LIMIT 1)")
                val ftsInsert=db.compileStatement("INSERT INTO media_search(rowid,source_id,kind,uid,name) SELECT rowid,source_id,kind,uid,name FROM media WHERE source_id=? AND kind=? AND uid=?")
                try {
                    items.distinctBy {Triple(it.sourceId,it.kind,it.uid)}.forEach {m ->
                        ftsDelete.clearBindings();ftsDelete.bindLong(1,m.sourceId);ftsDelete.bindString(2,m.kind.name);ftsDelete.bindString(3,m.uid);ftsDelete.executeUpdateDelete()
                        ftsInsert.clearBindings();ftsInsert.bindLong(1,m.sourceId);ftsInsert.bindString(2,m.kind.name);ftsInsert.bindString(3,m.uid);ftsInsert.executeInsert()
                    }
                } finally {ftsDelete.close();ftsInsert.close()}
            }
            db.setTransactionSuccessful()
        } finally {update.close();insert.close();member.close();db.endTransaction()}
    }
    /** Commit whole scan atomically: network failure cannot wipe a previously working catalogue. */
    fun commitScan(session:String,sourceId:Long,kinds:Set<Kind>) {
        val db=writableDatabase
        val oldToNew=mutableMapOf<Pair<String,String>,String>()
        db.beginTransaction()
        try {
            if(source(sourceId)?.type==SourceType.M3U && kinds.isNotEmpty()) {
                // Avoid comparing every old/new media row on large playlists.
                val refs=linkedSetOf<Pair<String,String>>()
                db.rawQuery("SELECT kind,id FROM favorites WHERE source_id=?",arrayOf(sourceId.toString())).use {c ->
                    while(c.moveToNext())refs.add(c.getString(0) to c.getString(1))
                }
                WatchHistory.list(appContext).filter {it.sourceId==sourceId}
                    .forEach {refs.add(it.kind to it.id)}
                // Only resolve the small set of stored references against the new scan.
                // Matching also requires the exact URL, eliminating ambiguous names.
                val query="""SELECT o.kind,o.uid,n.uid FROM media o JOIN scan_media n
                   ON n.session=? AND n.source_id=o.source_id AND n.kind=o.kind
                   AND n.name=o.name COLLATE NOCASE
                   AND (n.url=o.url OR
                     (CASE WHEN instr(n.url,'?')>0 THEN substr(n.url,1,instr(n.url,'?')-1) ELSE n.url END)=
                     (CASE WHEN instr(o.url,'?')>0 THEN substr(o.url,1,instr(o.url,'?')-1) ELSE o.url END))
                   WHERE o.source_id=? AND o.kind=? AND o.uid=?
                   AND o.uid<>n.uid LIMIT 2"""
                for((kind,oldUid) in refs) {
                    db.rawQuery(query,arrayOf(session,sourceId.toString(),kind,oldUid)).use {c ->
                        val found=mutableListOf<String>()
                        while(c.moveToNext())found.add(c.getString(2))
                        if(found.size==1)oldToNew[kind to oldUid]=found.first()
                    }
                }
                for((key,newId) in oldToNew) {
                    db.execSQL("""INSERT OR IGNORE INTO favorites(source_id,id,kind)
                        SELECT source_id,?,kind FROM favorites WHERE source_id=? AND kind=? AND id=?""",
                        arrayOf<Any>(newId,sourceId,key.first,key.second))
                    // Leave no stale favorite pointing to the old line-number ID.
                    // History is remapped separately after the SQLite commit.
                    db.delete("favorites", "source_id=? AND kind=? AND id=?",
                        arrayOf(sourceId.toString(),key.first,key.second))
                }
            }
            // Remove stale search rows left by older builds before row ids are reused.
            if(kinds.isNotEmpty())deleteOrphanSearchRows(db)
            // Apply only the differences. This used to delete every title of the source and copy
            // all of them back (276,000 rows, plus the whole search index and category links)
            // on every refresh, keeping the database busy for minutes. Unchanged titles keep
            // their row, so nothing is rewritten for them.
            val cols="id,category_id,category_name,name,url,artwork,extension,parent_id,subtitle,stalker_meta,epg_id,provider_added_at"
            val changed=cols.split(",").joinToString(" OR ") {"s.$it IS NOT media.$it"}
            val sameRow="s.session=? AND s.source_id=media.source_id AND s.uid=media.uid AND s.kind=media.kind"
            val sameRowM="s.session=? AND s.source_id=m.source_id AND s.uid=m.uid AND s.kind=m.kind"
            var removed=0L; var updated=0L; var added=0L
            for(kind in kinds) {
                val k=kind.name
                // Titles the provider no longer lists.
                db.execSQL("DELETE FROM media_search WHERE rowid IN (SELECT m.rowid FROM media m WHERE m.source_id=? AND m.kind=? AND NOT EXISTS (SELECT 1 FROM scan_media s WHERE $sameRowM))",
                    arrayOf<Any>(sourceId,k,session))
                removed+=db.compileStatement("DELETE FROM media WHERE source_id=? AND kind=? AND NOT EXISTS (SELECT 1 FROM scan_media s WHERE $sameRow)").use {
                    it.bindLong(1,sourceId); it.bindString(2,k); it.bindString(3,session); it.executeUpdateDelete().toLong() }
                // Renamed titles: their search row is written again below.
                db.execSQL("DELETE FROM media_search WHERE rowid IN (SELECT m.rowid FROM media m JOIN scan_media s ON $sameRowM WHERE m.source_id=? AND m.kind=? AND s.name IS NOT m.name)",
                    arrayOf<Any>(session,sourceId,k))
                // Changed titles, updated in place (same row, so pages and search stay put).
                updated+=db.compileStatement("UPDATE media SET ($cols)=(SELECT $cols FROM scan_media s WHERE $sameRow) WHERE source_id=? AND kind=? AND EXISTS (SELECT 1 FROM scan_media s WHERE $sameRow AND ($changed))").use {
                    it.bindString(1,session); it.bindLong(2,sourceId); it.bindString(3,k); it.bindString(4,session); it.executeUpdateDelete().toLong() }
                // New titles.
                added+=db.compileStatement("INSERT INTO media(source_id,uid,kind,$cols) SELECT s.source_id,s.uid,s.kind,${cols.split(",").joinToString(",") {"s.$it"}} FROM scan_media s WHERE s.session=? AND s.source_id=? AND s.kind=? AND NOT EXISTS (SELECT 1 FROM media m WHERE m.source_id=s.source_id AND m.uid=s.uid AND m.kind=s.kind)").use {
                    it.bindString(1,session); it.bindLong(2,sourceId); it.bindString(3,k); it.executeUpdateDelete().toLong() }
                // Search rows for new and renamed titles (and any that went missing).
                db.execSQL("INSERT INTO media_search(rowid,source_id,kind,uid,name) SELECT m.rowid,m.source_id,m.kind,m.uid,m.name FROM media m WHERE m.source_id=? AND m.kind=? AND NOT EXISTS (SELECT 1 FROM media_search f WHERE f.rowid=m.rowid)",
                    arrayOf<Any>(sourceId,k))
                // Category links: drop the ones gone or renamed, add the new ones.
                db.execSQL("""DELETE FROM media_category_memberships WHERE source_id=? AND kind=? AND NOT EXISTS (SELECT 1 FROM scan_media_memberships s
                    WHERE s.session=? AND s.source_id=media_category_memberships.source_id AND s.kind=media_category_memberships.kind
                    AND s.uid=media_category_memberships.uid AND s.category_id=media_category_memberships.category_id
                    AND s.category_name=media_category_memberships.category_name)""", arrayOf<Any>(sourceId,k,session))
                db.execSQL("""INSERT OR IGNORE INTO media_category_memberships
                    (source_id,kind,uid,category_id,category_name)
                    SELECT source_id,kind,uid,category_id,category_name
                    FROM scan_media_memberships WHERE session=? AND source_id=? AND kind=?""",
                    arrayOf<Any>(session,sourceId,k))
            }
            AppLog.recordApp("SOURCE","LIBRARY_CHANGES","added=$added updated=$updated removed=$removed kinds=${kinds.joinToString("+")}")
            // Staged copy: emptied in one step when it holds only this refresh (one refresh runs at a
            // time). Deleting ~280,000 staged rows one by one kept the refresh going ~30 s longer.
            for(table in listOf("scan_media_memberships","scan_media")) {
                val onlyThis=db.rawQuery("SELECT MIN(session),MAX(session) FROM $table",null).use { c ->
                    !c.moveToFirst() || c.isNull(0) || (c.getString(0)==session && c.getString(1)==session) }
                if(onlyThis) db.execSQL("DELETE FROM $table") else db.delete(table,"session=?",arrayOf(session))
            }
            db.setTransactionSuccessful()
        } finally {db.endTransaction()}
        if(oldToNew.isNotEmpty())WatchHistory.remapIds(appContext,sourceId,oldToNew)
    }
    fun abortScan(session:String) {
        val db=writableDatabase;db.beginTransaction()
        try {
            db.delete("scan_media_memberships","session=?",arrayOf(session))
            db.delete("scan_media","session=?",arrayOf(session))
            db.setTransactionSuccessful()
        } finally {db.endTransaction()}
    }
    /** Category list with real names: a stand-in label ("Group 6", or the bare id), written when
     * titles arrived before the provider's category directory, is replaced by the real name
     * from any table that knows it. The stand-in label used to stay forever. */
    fun categories(sourceId: Long, kind: Kind): List<Category> {
        // Live: the list took 0.4-1.6 s on every open (it groups every channel's category links).
        // Kept in memory, and reused only while a quick check on the two tables (row counts and
        // newest row numbers) still matches; any refresh, edit or rename changes one of them.
        if(kind!=Kind.LIVE)return categoriesFresh(sourceId,kind)
        val check=runCatching { liveCategoryCheck(sourceId) }.getOrNull() ?: return categoriesFresh(sourceId,kind)
        liveCategoryCache[sourceId]?.let { (seen,list) -> if(seen==check)return list }
        val list=categoriesFresh(sourceId,kind)
        // Read again: a stand-in name repair inside categoriesFresh changes the names it saved.
        val after=runCatching { liveCategoryCheck(sourceId) }.getOrNull()
        if(after!=null)liveCategoryCache[sourceId]=after to list
        return list
    }

    private fun liveCategoryCheck(sourceId: Long): String =
        readableDatabase.rawQuery("SELECT (SELECT COUNT(*) FROM vod_categories WHERE source_id=?1 AND kind='LIVE')," +
            "(SELECT total(length(name)) FROM vod_categories WHERE source_id=?1 AND kind='LIVE'),(SELECT MAX(rowid) FROM vod_categories)," +
            "(SELECT COUNT(*) FROM media_category_memberships WHERE source_id=?1 AND kind='LIVE'),(SELECT MAX(rowid) FROM media_category_memberships)",
            arrayOf(sourceId.toString())).use { c ->
            if(!c.moveToFirst())"" else (0 until 5).joinToString("|") { c.getString(it).orEmpty() }
        }

    private fun categoriesFresh(sourceId: Long, kind: Kind): List<Category> {
        val started=System.currentTimeMillis()
        val list=categoriesStored(sourceId,kind)
        slowRead("categories","kind=${kind.name} count=${list.size}",started)
        repairStandInNames(sourceId)
        if(list.none {isStandInName(it)})return list
        val real=HashMap<String,String>()
        fun learn(id:String?,name:String?) {
            if(id.isNullOrBlank() || name.isNullOrBlank())return
            if(!isStandInName(Category(id,name,kind)))real.putIfAbsent(id,name)
        }
        if(kind!=Kind.LIVE) runCatching { rawVodDirectory(sourceId).forEach {learn(it.id,it.name)} }
        runCatching {
            // This kind's names only: Movies and Series often reuse the same category numbers.
            readableDatabase.rawQuery("SELECT id,name FROM vod_categories WHERE source_id=? AND kind=?",arrayOf(sourceId.toString(),kind.name)).use {c ->
                while(c.moveToNext())learn(c.getString(0),c.getString(1))
            }
            readableDatabase.rawQuery("SELECT DISTINCT category_id,category_name FROM media_category_memberships WHERE source_id=? AND kind=? AND category_name NOT LIKE 'Group %' LIMIT 5000",
                arrayOf(sourceId.toString(),kind.name)).use {c -> while(c.moveToNext())learn(c.getString(0),c.getString(1)) }
        }
        return list.map {cat -> real[cat.id]?.takeIf {isStandInName(cat)}?.let {cat.copy(name=it)} ?: cat }
    }

    /** Real category names this device knows for a source (stand-ins left out). */
    private fun knownCategoryNames(db:SQLiteDatabase, sourceId:Long, kind:Kind):Map<String,String> {
        val out=HashMap<String,String>()
        fun learn(id:String?,name:String?) {
            if(id.isNullOrBlank() || name.isNullOrBlank())return
            if(!isStandInName(Category(id,name,kind)))out.putIfAbsent(id,name)
        }
        runCatching { db.rawQuery("SELECT id,name FROM vod_categories WHERE source_id=? AND kind=?",arrayOf(sourceId.toString(),kind.name)).use { c -> while(c.moveToNext())learn(c.getString(0),c.getString(1)) } }
        if(kind!=Kind.LIVE) runCatching { db.rawQuery("SELECT route_id,name FROM vod_raw_directory WHERE source_id=?",arrayOf(sourceId.toString())).use { c -> while(c.moveToNext())learn(c.getString(0),c.getString(1)) } }
        return out
    }

    /** Background: give saved titles the real names of categories they were saved under as
     *  stand-ins (once per source per app run; cheap when there is nothing to fix). */
    private fun repairStandInNames(sourceId:Long) {
        if(!REPAIRED.add(sourceId))return
        CLEANUP.execute {
            runCatching { CatalogDatabase(appContext).use { helper ->
                val db=helper.writableDatabase
                // Only categories that still have stand-in titles (one quick check first).
                for(kind in Kind.values()) {
                val broken=db.rawQuery("SELECT DISTINCT category_id FROM media WHERE source_id=? AND kind=? AND category_name LIKE 'Group %'",arrayOf(sourceId.toString(),kind.name)).use { c ->
                    buildSet { while(c.moveToNext()) add(c.getString(0)) } }
                if(broken.isEmpty())continue
                val known=helper.knownCategoryNames(db,sourceId,kind)
                known.filterKeys { it in broken }.forEach { (id,name) ->
                    val raw=id.substringAfterLast("::")
                    val stand=arrayOf("Group $raw","Group $id",id,raw,"")
                    val marks=stand.joinToString(",") { "?" }
                    db.execSQL("UPDATE media SET category_name=? WHERE source_id=? AND category_id=? AND category_name IN ($marks)", arrayOf<Any>(name,sourceId,id,*stand))
                    db.execSQL("UPDATE media_category_memberships SET category_name=? WHERE source_id=? AND category_id=? AND category_name IN ($marks)", arrayOf<Any>(name,sourceId,id,*stand))
                    liveCategoryCache.remove(sourceId)
                }
                }
            } }
        }
    }

    private fun isStandInName(c:Category):Boolean {
        val name=c.name.trim()
        val raw=c.id.substringAfterLast("::")
        return name.isEmpty() || name==c.id || name==raw || name=="Group $raw" || name=="Group ${c.id}"
    }

    private fun categoriesStored(sourceId: Long, kind: Kind): List<Category> {
        if(kind==Kind.LIVE) {
            return readableDatabase.rawQuery(
                "SELECT cid,COALESCE(MAX(CASE WHEN priority=0 THEN NULLIF(nm,'') END),MAX(NULLIF(nm,'')),cid) AS label FROM (" +
                    "SELECT id AS cid,name AS nm,0 AS priority FROM vod_categories WHERE source_id=? AND kind=? " +
                    "UNION ALL SELECT category_id AS cid,category_name AS nm,1 AS priority FROM media_category_memberships WHERE source_id=? AND kind=?" +
                ") WHERE cid IS NOT NULL AND cid NOT IN ('','0','*') GROUP BY cid ORDER BY label COLLATE NOCASE",
                arrayOf(sourceId.toString(),Kind.LIVE.name,sourceId.toString(),Kind.LIVE.name)).use {cursor ->
                buildList { while(cursor.moveToNext()) add(Category(cursor.getString(0),cursor.getString(1) ?: cursor.getString(0),Kind.LIVE)) }
            }
        }
        val indexed=readableDatabase.rawQuery(
            // Loose index scan over idx_membership_browse: hops between distinct category ids
            // instead of grouping every membership row (hundreds of thousands on big libraries).
            "WITH RECURSIVE cats(cid) AS (SELECT MIN(category_id) FROM media_category_memberships WHERE source_id=?1 AND kind=?2 " +
            "UNION ALL SELECT (SELECT MIN(category_id) FROM media_category_memberships WHERE source_id=?1 AND kind=?2 AND category_id>cats.cid) FROM cats WHERE cats.cid IS NOT NULL) " +
            "SELECT cid,COALESCE(NULLIF((SELECT name FROM vod_categories v WHERE v.source_id=?1 AND v.kind=?2 AND v.id=cid),''),NULLIF((SELECT category_name FROM media_category_memberships x WHERE x.source_id=?1 AND x.kind=?2 AND x.category_id=cid LIMIT 1),''),cid) AS nm FROM cats WHERE cid IS NOT NULL ORDER BY nm COLLATE NOCASE",
            arrayOf(sourceId.toString(),kind.name)).use {c ->
            buildList {while(c.moveToNext())add(Category(c.getString(0),c.getString(1),kind))}
        }
        if(kind==Kind.LIVE)return indexed
        val known=indexed.associateBy {it.id}.toMutableMap()
        // Stalker (route ids are unique per module): a category whose saved titles are all of the
        // other kind belongs there, never here (while a refresh or an update re-read the portal,
        // Series showed Movies groups until the routes were checked again).
        val other=if(kind==Kind.MOVIE)Kind.SERIES else Kind.MOVIE
        val otherOnly=runCatching { readableDatabase.rawQuery(
            "WITH RECURSIVE cats(cid) AS (SELECT MIN(category_id) FROM media_category_memberships WHERE source_id=?1 AND kind=?2 " +
            "UNION ALL SELECT (SELECT MIN(category_id) FROM media_category_memberships WHERE source_id=?1 AND kind=?2 AND category_id>cats.cid) FROM cats WHERE cats.cid IS NOT NULL) " +
            "SELECT cid FROM cats WHERE cid IS NOT NULL",
            arrayOf(sourceId.toString(),other.name)).use {c -> buildSet {while(c.moveToNext())add(c.getString(0))}} }
            .getOrDefault(emptySet()) - known.keys
        fun mine(list:Collection<Category>)=list.filter {it.id !in otherOnly}
        val routes=rawVodDirectory(sourceId)
        if(routes.isEmpty()) {
            // Xtream/M3U: list the provider's category directory as soon as it is
            // fetched, before titles are indexed (TiviMate-style); opening one loads it.
            vodCategories(sourceId,kind).forEach {known.putIfAbsent(it.id,it)}
            // Xtream / M3U: Movies and Series can reuse a category number for different groups,
            // so the provider's own list for this kind is kept as it is.
            return known.values.sortedBy {it.name.lowercase(Locale.ROOT)}
        }
        // Stalker: routes published for this kind by the directory seed.
        vodCategories(sourceId,kind).forEach {known.putIfAbsent(it.id,it)}
        val checked=checkedVodRoutes(sourceId)
        // Keep failed/unverified routes visible so the user can open/retry them.
        // Once a route is classified, only the observed Movie or Series view owns it.
        // Not checked yet: a name that clearly says Movies (or Series) is kept out of the other
        // list straight away ("AHA | TAMIL MOVIES" never shows under Series). Names that say
        // neither (or both) stay in both until checked.
        routes.filter {it.id !in checked && routeNameKind(it.name).let { k -> k == null || k == kind }}.forEach {route ->
            known.putIfAbsent(route.id,Category(route.id,route.name,kind))
        }
        return mine(known.values).sortedBy {it.name.lowercase(Locale.ROOT)}
    }
    /** MOVIE or SERIES when a category name says only one of them, else null. */
    private fun routeNameKind(name:String):Kind? {
        val words=name.uppercase(Locale.ROOT).split(Regex("[^A-Z0-9]+")).filter {it.isNotEmpty()}.toSet()
        val movie=words.any {it in MOVIE_WORDS}
        val series=words.any {it in SERIES_WORDS}
        return when { movie && !series -> Kind.MOVIE; series && !movie -> Kind.SERIES; else -> null }
    }
    fun count(sourceId: Long, kind: Kind): Int = readableDatabase.rawQuery("SELECT COUNT(*) FROM media WHERE source_id=? AND kind=?", arrayOf(sourceId.toString(),kind.name)).use { c -> c.moveToFirst();c.getInt(0) }
    /** Counts browsable parent titles, excluding cached Series episode children. */
    fun countBrowseTitles(sourceId:Long,kind:Kind):Long = readableDatabase.rawQuery(
        "SELECT COUNT(*) FROM media WHERE source_id=? AND kind=? AND (kind<>'SERIES' OR parent_id IS NULL OR parent_id='')",
        arrayOf(sourceId.toString(),kind.name)).use {c->c.moveToFirst();c.getLong(0)}
    /** Count unique browsable items in one category without counting category memberships twice. */
    fun countCategoryBrowseTitles(sourceId:Long,kind:Kind,category:String):Long = readableDatabase.rawQuery(
        "SELECT COUNT(*) FROM media_category_memberships mc JOIN media m ON m.source_id=mc.source_id AND m.kind=mc.kind AND m.uid=mc.uid " +
            "WHERE mc.source_id=? AND mc.kind=? AND mc.category_id=? AND (m.kind<>'SERIES' OR m.parent_id IS NULL OR m.parent_id='')",
        arrayOf(sourceId.toString(),kind.name,category)).use {c->c.moveToFirst();c.getLong(0)}
    /** Live channels of the chosen categories, A–Z, one page: filtered in the database so a
     *  small category of a 50,000-channel source never pages through every channel. */
    fun mediaInCategories(sourceId:Long,kind:Kind,categories:Set<String>,search:String?,limit:Int,offset:Int):List<MediaEntry> {
        if(categories.isEmpty())return emptyList()
        val args=mutableListOf(sourceId.toString(),kind.name)
        args.addAll(categories)
        val term=search?.trim().orEmpty()
        val like=if(term.isBlank()) "" else " AND name LIKE ? ESCAPE '\\'"
        if(term.isNotBlank()) args.add("%"+term.replace("\\","\\\\").replace("%","\\%").replace("_","\\_")+"%")
        args.add(limit.coerceIn(1,500).toString()); args.add(offset.coerceAtLeast(0).toString())
        return readableDatabase.rawQuery(
            "SELECT source_id,id,kind,category_id,category_name,name,url,artwork,extension,parent_id,subtitle,stalker_meta,epg_id,uid FROM media " +
                "WHERE source_id=? AND kind=? AND category_id IN (${categories.joinToString(","){"?"}})$like ORDER BY name COLLATE NOCASE ASC LIMIT ? OFFSET ?",
            args.toTypedArray()).use { c ->
            buildList { while(c.moveToNext()) add(MediaEntry(c.getLong(0),c.getString(1),Kind.valueOf(c.getString(2)),c.getString(3),c.getString(4),c.getString(5),c.getString(6)?:"",c.getString(7)?:"",c.getString(8)?:"",c.getString(9)?:"",c.getString(10)?:"",c.getString(11)?:"",c.getString(12)?:"",c.getString(13)?:c.getString(1))) }
        }
    }
    fun media(sourceId: Long, kind: Kind, cat: String? = null, search: String? = null, onlyFavorites: Boolean = false, limit: Int = 300, offset: Int = 0, sort: VodSort = VodSort.NAME_ASC, prefixOnly:Boolean=false): List<MediaEntry> {
        val started=System.currentTimeMillis()
        val rows=queryMedia(sourceId,kind,cat,search,onlyFavorites,limit,offset,sort,prefixOnly,viaMembership=cat!=null)
        slowRead("source_page","kind=${kind.name} category=${cat!=null} search=${search!=null} offset=$offset rows=${rows.size}",started)
        // Legacy rows imported before memberships existed only carry media.category_id.
        if(cat!=null&&rows.isEmpty()&&offset==0)return queryMedia(sourceId,kind,cat,search,onlyFavorites,limit,offset,sort,prefixOnly,viaMembership=false)
        return rows
    }
    private fun queryMedia(sourceId: Long, kind: Kind, cat: String?, search: String?, onlyFavorites: Boolean, limit: Int, offset: Int, sort: VodSort, prefixOnly:Boolean, viaMembership:Boolean): List<MediaEntry> {
        val args = mutableListOf<String>()
        val filters = StringBuilder()
        val from:String
        if (cat != null && viaMembership) {
            // Drive from the (source,kind,category) membership slice, then join media by key.
            from="media_category_memberships mc JOIN media m ON m.source_id=mc.source_id AND m.kind=mc.kind AND m.uid=mc.uid"
            filters.append("mc.source_id=? AND mc.kind=? AND mc.category_id=?")
            args.add(sourceId.toString());args.add(kind.name);args.add(cat)
        } else {
            from="media m"
            filters.append("m.source_id=? AND m.kind=?")
            args.add(sourceId.toString());args.add(kind.name)
            if (cat != null) { filters.append(" AND m.category_id=?");args.add(cat) }
        }
        // Episode rows belong in the show's episode pane, not in every
        // Movies/Series carousel beside their parent title.
        if(kind==Kind.SERIES && search==null)filters.append(" AND (m.parent_id IS NULL OR m.parent_id='')")
        if (search != null) { filters.append(" AND m.name LIKE ? ESCAPE '\\'"); args.add((if(prefixOnly) "" else "%")+search.replace("\\","\\\\").replace("%","\\%").replace("_","\\_")+"%") }
        if (onlyFavorites) filters.append(" AND EXISTS (SELECT 1 FROM favorites f WHERE f.source_id=m.source_id AND f.kind=m.kind AND f.id=m.uid)")
        args.add(limit.coerceIn(1,500).toString());args.add(offset.coerceAtLeast(0).toString())
        // Plain name order lets SQLite walk idx_media_browse/idx_media_cat; ties keep index (rowid) order.
        val tie=if(cat!=null&&viaMembership)", m.id" else ""
        val ordering=when(sort) {
            VodSort.NAME_ASC->"m.name COLLATE NOCASE ASC$tie"
            VodSort.NAME_DESC->"m.name COLLATE NOCASE DESC$tie"
            VodSort.RECENTLY_LOADED->"m.provider_added_at DESC, m.rowid DESC"
            VodSort.EARLIER_LOADED->"CASE WHEN m.provider_added_at>0 THEN 1 ELSE 0 END DESC, CASE WHEN m.provider_added_at>0 THEN m.provider_added_at ELSE m.rowid END ASC"
            VodSort.RATING->"$RATING_SQL DESC, m.name COLLATE NOCASE ASC"
            VodSort.RELEASE_YEAR->"$YEAR_SQL DESC, m.name COLLATE NOCASE ASC"
        }
        return readableDatabase.rawQuery("SELECT m.source_id,m.id,m.kind,m.category_id,m.category_name,m.name,m.url,m.artwork,m.extension,m.parent_id,m.subtitle,m.stalker_meta,m.epg_id,m.uid FROM $from WHERE $filters ORDER BY $ordering LIMIT ? OFFSET ?",args.toTypedArray()).use { c ->
            buildList { while(c.moveToNext()) add(MediaEntry(c.getLong(0),c.getString(1),Kind.valueOf(c.getString(2)),c.getString(3),c.getString(4),c.getString(5),c.getString(6)?:"",c.getString(7)?:"",c.getString(8)?:"",c.getString(9)?:"",c.getString(10)?:"",c.getString(11)?:"",c.getString(12)?:"",c.getString(13)?:c.getString(1))) }
        }
    }
    /** A globally paged All/Favorites catalogue over checked sources.
     * Media identities always retain their original sourceId. */
    private fun ftsExpression(query:String):String? {
        val tokens=Regex("[\\p{L}\\p{N}]+").findAll(query.lowercase(Locale.ROOT))
            .map {it.value}.filter {it.isNotBlank()}.distinct().take(8).toList()
        if(tokens.isEmpty())return null
        return tokens.joinToString(" AND ") {token -> "name:${token.replace("\"","") }*"}
    }
    /**
     * Spelling-tolerant candidates: every word's consonants in order, starting a word
     * ("pathan" → name LIKE 'p%t%n%' OR '% p%t%n%'). The caller checks the skeleton.
     */
    fun mediaBySkeleton(sourceIds:List<Long>,kind:Kind,skeletonWords:List<String>,limit:Int=400):List<MediaEntry> {
        if(sourceIds.isEmpty()||skeletonWords.isEmpty())return emptyList()
        val words=skeletonWords.filter{it.isNotBlank()}.take(4)
        val args=ArrayList<String>()
        sourceIds.forEach{args+=it.toString()}
        args+=kind.name
        val clauses=words.joinToString(" AND "){w->
            val pattern=w.toCharArray().joinToString("%")+"%"
            args+=pattern; args+="% $pattern"
            "(m.name LIKE ? OR m.name LIKE ?)"
        }
        args+=limit.coerceIn(1,800).toString()
        val parent=if(kind==Kind.SERIES)" AND (m.parent_id IS NULL OR m.parent_id='')" else ""
        val sql="SELECT m.source_id,m.id,m.kind,m.category_id,m.category_name,m.name,m.url,m.artwork,m.extension,m.parent_id,m.subtitle,m.stalker_meta,m.epg_id,m.uid,m.provider_added_at FROM media m WHERE m.source_id IN (${sourceIds.joinToString(","){"?"}}) AND m.kind=? $parent AND $clauses LIMIT ?"
        return runCatching { readableDatabase.rawQuery(sql,args.toTypedArray()).use {c -> buildList {
            while(c.moveToNext()) add(MediaEntry(c.getLong(0),c.getString(1),Kind.valueOf(c.getString(2)),
                c.getString(3),c.getString(4),c.getString(5),c.getString(6)?:"",c.getString(7)?:"",
                c.getString(8)?:"",c.getString(9)?:"",c.getString(10)?:"",c.getString(11)?:"",
                c.getString(12)?:"",c.getString(13)?:c.getString(1),providerAddedAt=c.getLong(14)))
        } } }.getOrDefault(emptyList())
    }

    /** Titles in a category (its own titles plus extra listings), counted from the indexes. -1 if unknown. */
    private fun categorySize(sourceIds:List<Long>,kind:Kind,categoryId:String):Int = runCatching {
        val ph=sourceIds.joinToString(",") { "?" }
        val ids=sourceIds.map { it.toString() }
        val args=(ids+listOf(kind.name,categoryId)+ids+listOf(kind.name,categoryId)).toTypedArray()
        readableDatabase.rawQuery(
            "SELECT (SELECT COUNT(*) FROM media WHERE source_id IN ($ph) AND kind=? AND category_id=?)+" +
                "(SELECT COUNT(*) FROM media_category_memberships WHERE source_id IN ($ph) AND kind=? AND category_id=?)", args
        ).use { c -> if (c.moveToFirst()) c.getInt(0) else -1 }
    }.getOrDefault(-1)

    fun mediaFromSources(sourceIds:List<Long>,kind:Kind,onlyFavorites:Boolean=false,
        limit:Int=150,offset:Int=0,sort:VodSort=VodSort.NAME_ASC,query:String?=null,
        prefixOnly:Boolean=false,categoryId:String?=null):List<MediaEntry> {
        if(sourceIds.isEmpty())return emptyList()
        // Several sources, newest first: each source reads its own date index and the lists are
        // merged (one query over several sources has to sort all their titles).
        if(sourceIds.size>1 && sort==VodSort.RECENTLY_LOADED && query.isNullOrBlank() && categoryId.isNullOrBlank() && offset+limit<=2000) {
            val each=offset.coerceAtLeast(0)+limit.coerceIn(1,500)
            return sourceIds.distinct().flatMap { mediaFromSources(listOf(it),kind,onlyFavorites,each,0,sort,null,prefixOnly,null) }
                .sortedByDescending { it.providerAddedAt }.drop(offset.coerceAtLeast(0)).take(limit.coerceIn(1,500))
        }
        val placeholders=sourceIds.joinToString(",") { "?" }
        // With "+m.source_id" the column has no type, so the ids (passed as text) must be cast:
        // otherwise nothing matched and "All" read every title to show none (6.6 s, rows=0).
        val castPlaceholders=sourceIds.joinToString(",") { "CAST(? AS INTEGER)" }
        val fav=if(onlyFavorites)
            " AND EXISTS(SELECT 1 FROM favorites f WHERE f.source_id=m.source_id AND f.kind=m.kind AND f.id=m.uid)" else ""
        val parent=if(kind==Kind.SERIES)" AND (m.parent_id IS NULL OR m.parent_id='')" else ""
        val selectedCategory=categoryId?.takeIf {it.isNotBlank() && query?.isBlank()!=false}
        // A category: first collect its titles (from the title's own category and from the
        // extra-category list), then sort only those. The old "this category OR listed in it"
        // test could not use an index and checked every title of a 250,000-title source.
        val categoryFilter=if(selectedCategory!=null)
            " AND m.rowid IN (SELECT c1.rowid FROM media c1 WHERE c1.source_id IN ($placeholders) AND c1.kind=? AND c1.category_id=?" +
                " UNION ALL SELECT c2.rowid FROM media_category_memberships mc JOIN media c2 ON c2.source_id=mc.source_id AND c2.uid=mc.uid AND c2.kind=mc.kind" +
                " WHERE mc.source_id IN ($placeholders) AND mc.kind=? AND mc.category_id=?)"
            else ""
        val categoryArgs:List<String> = if(selectedCategory==null) emptyList() else
            sourceIds.map{it.toString()} + listOf(kind.name,selectedCategory) + sourceIds.map{it.toString()} + listOf(kind.name,selectedCategory)
        // Several sources, A–Z: read the type+name index in order and filter by source, so a
        // page of 80 needs no sort of the whole library ("+" keeps SQLite off the per-source index).
        // Only when the chosen sources hold most of this type's titles: otherwise the walk would
        // pass every title of a big source that isn't shown (small portals got slow).
        // Browsing only: a search matches few titles, so walking every title in name order to
        // test the words would leave Home's results blank for seconds on a big library.
        val multiNameOrder=sourceIds.size>1 && selectedCategory==null && query.isNullOrBlank() && (sort==VodSort.NAME_ASC || sort==VodSort.NAME_DESC) &&
            chosenShare(sourceIds,kind)>=0.6
        // A small category: fetch its titles by row id and sort just those. Otherwise SQLite walked
        // every title of the type in name order looking for them (1.8 s on a TV for a 1-title
        // category of a 250,000-title source). A big category keeps the name-order walk, which
        // finds a first page quickly. "+" stops SQLite choosing the name index; the source ids are
        // cast because Android passes them as text and a "+" column has no type to convert them.
        val smallCategory=selectedCategory!=null && fav.isEmpty() &&
            (sort==VodSort.NAME_ASC || sort==VodSort.NAME_DESC) &&
            categorySize(sourceIds,kind,selectedCategory) in 0..4000
        val sourceColumn=if(multiNameOrder || smallCategory) "+m.source_id" else "m.source_id"
        val ordering=when(sort) {
            VodSort.NAME_ASC->"m.name COLLATE NOCASE ASC, m.rowid ASC"
            VodSort.NAME_DESC->"m.name COLLATE NOCASE DESC, m.rowid DESC"
            VodSort.RECENTLY_LOADED->"m.provider_added_at DESC, m.rowid DESC"
            VodSort.EARLIER_LOADED->"CASE WHEN m.provider_added_at>0 THEN 1 ELSE 0 END DESC, CASE WHEN m.provider_added_at>0 THEN m.provider_added_at ELSE m.rowid END ASC"
            VodSort.RATING->"$RATING_SQL DESC, m.name COLLATE NOCASE ASC"
            VodSort.RELEASE_YEAR->"$YEAR_SQL DESC, m.name COLLATE NOCASE ASC"
        }
        val search=query?.trim().orEmpty()
        // One character matches almost every title: use names starting with it (an index range
        // read in name order) instead of every word starting with it (a huge FTS match + sort).
        val oneChar=search.length==1
        val fts=if(search.isNotBlank() && !oneChar)ftsExpression(search) else null
        fun likeTerm(term:String)=(if(oneChar) "" else "%")+term.replace("\\","\\\\").replace("%","\\%").replace("_","\\_")+"%"
        val args=if(fts!=null) arrayOf(fts)+sourceIds.map{it.toString()}.toTypedArray()+arrayOf(kind.name)+
            categoryArgs.toTypedArray()+
            arrayOf(limit.coerceIn(1,500).toString(),offset.coerceAtLeast(0).toString())
            else sourceIds.map{it.toString()}.toMutableList().apply {
                add(kind.name)
                addAll(categoryArgs)
                if(search.isNotBlank()) search.split(Regex("\\s+")).filter {it.isNotBlank()}.take(8).forEach {term ->
                    add(likeTerm(term))
                }
                add(limit.coerceIn(1,500).toString());add(offset.coerceAtLeast(0).toString())
            }.toTypedArray()
        fun readRows(useFts:Boolean):List<MediaEntry> {
            val activeFts=useFts && fts!=null
            // The search index is read first and only its matches are sorted. Written as a join,
            // SQLite (without statistics) walked every title in name order and tested each one
            // against the index: 17-50 s on a desktop for a rare word, minutes on a TV.
            val activeWhere=if(activeFts) "m.rowid IN (SELECT rowid FROM media_search WHERE media_search MATCH ?) AND m.source_id IN ($placeholders) AND m.kind=? $parent $categoryFilter $fav"
                else if(smallCategory) "+m.source_id IN ($castPlaceholders) AND +m.kind=? $parent $categoryFilter"
                else "$sourceColumn IN (${if(multiNameOrder) castPlaceholders else placeholders}) AND m.kind=? $parent $categoryFilter $fav" +
                    (if(search.isBlank()) "" else search.split(Regex("\\s+")).filter {it.isNotBlank()}.take(8).joinToString("") {" AND m.name LIKE ? ESCAPE '\\'"})
            val activeArgs=if(activeFts) args else sourceIds.map{it.toString()}.toMutableList().apply {
                add(kind.name)
                addAll(categoryArgs)
                if(search.isNotBlank()) search.split(Regex("\\s+")).filter {it.isNotBlank()}.take(8).forEach {term ->
                    add(likeTerm(term))
                }
                add(limit.coerceIn(1,500).toString()); add(offset.coerceAtLeast(0).toString())
            }.toTypedArray()
            val from="media m"
            val sql="SELECT m.source_id,m.id,m.kind,m.category_id,m.category_name,m.name,m.url,m.artwork,m.extension,m.parent_id,m.subtitle,m.stalker_meta,m.epg_id,m.uid,m.provider_added_at FROM $from WHERE $activeWhere ORDER BY $ordering LIMIT ? OFFSET ?"
            return readableDatabase.rawQuery(sql,activeArgs).use {c -> buildList {
                while(c.moveToNext()) add(MediaEntry(c.getLong(0),c.getString(1),Kind.valueOf(c.getString(2)),
                    c.getString(3),c.getString(4),c.getString(5),c.getString(6)?:"",c.getString(7)?:"",
                    c.getString(8)?:"",c.getString(9)?:"",c.getString(10)?:"",c.getString(11)?:"",
                    c.getString(12)?:"",c.getString(13)?:c.getString(1),providerAddedAt=c.getLong(14)))
            } }
        }
        // FTS can be stale after an interrupted import or an older database upgrade.
        // Fall back to a bounded LIKE search so a valid title is not hidden just
        // because its FTS row has not yet been rebuilt.
        val started=System.currentTimeMillis()
        var fallback=false
        val indexed = if (fts != null) runCatching { readRows(true) }.getOrElse { fallback=true; readRows(false) }
            else readRows(false)
        return (if(indexed.isEmpty() && fts!=null && !fallback) { fallback=true; readRows(false) } else indexed).also {
            slowRead("library_page","sources=${sourceIds.size} kind=${kind.name} sort=${sort.name} category=${selectedCategory!=null} search=${search.isNotBlank()} fallback=$fallback offset=$offset rows=${it.size}",started)
        }
    }
    /**
     * Retrieves every indexed episode for one series across all provider
     * categories/seasons. Auto-next must not stop at the end of the current
     * season's category when the following season is already indexed.
     */
    /** Cheap change marker for cached Home rails: the newest media row id and row count of sources. */
    fun catalogStamp(): String = runCatching {
        readableDatabase.rawQuery("SELECT IFNULL(MAX(rowid),0) FROM media", null).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
    }.getOrDefault(0L).toString() + ":" + runCatching { sources().size }.getOrDefault(0)

    fun episodesForSeries(sourceId: Long, parent: String): List<MediaEntry> = readableDatabase.rawQuery(
        "SELECT source_id,id,kind,category_id,category_name,name,url,artwork,extension,parent_id,subtitle,stalker_meta,epg_id,uid FROM media WHERE source_id=? AND kind='SERIES' AND parent_id=? ORDER BY rowid ASC, uid COLLATE NOCASE",
        arrayOf(sourceId.toString(), parent)
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(MediaEntry(
                cursor.getLong(0), cursor.getString(1), Kind.SERIES,
                cursor.getString(3), cursor.getString(4), cursor.getString(5),
                cursor.getString(6) ?: "", cursor.getString(7) ?: "", cursor.getString(8) ?: "",
                cursor.getString(9) ?: "", cursor.getString(10) ?: "", cursor.getString(11) ?: "",
                cursor.getString(12) ?: "", cursor.getString(13) ?: cursor.getString(1)
            ))
        }
    }

    /** Retrieve episodes by parent/category for season-detail screens. */
    fun episodesForParent(sourceId:Long,parent:String,category:String):List<MediaEntry> = readableDatabase.rawQuery(
        "SELECT source_id,id,kind,category_id,category_name,name,url,artwork,extension,parent_id,subtitle,stalker_meta,epg_id,uid FROM media WHERE source_id=? AND kind='SERIES' AND parent_id=? AND (category_id=? OR EXISTS (SELECT 1 FROM media_category_memberships x WHERE x.source_id=media.source_id AND x.kind=media.kind AND x.uid=media.uid AND x.category_id=?)) ORDER BY name COLLATE NOCASE, uid",
        arrayOf(sourceId.toString(),parent,category,category)).use { c ->
        buildList { while(c.moveToNext()) add(MediaEntry(c.getLong(0),c.getString(1),Kind.SERIES,
            c.getString(3),c.getString(4),c.getString(5),c.getString(6)?:"",c.getString(7)?:"",
            c.getString(8)?:"",c.getString(9)?:"",c.getString(10)?:"",c.getString(11)?:"",
            c.getString(12)?:"",c.getString(13)?:c.getString(1))) }
    }
    /** Stable provider identity lookup. Never depend on a search result window to resume an episode. */
    /** 1-based place of a Live channel in its list (name order, as in Live TV): its channel number. */
    fun livePosition(sourceId:Long,categoryId:String?,uid:String):Int? {
        val database=readableDatabase
        val current=database.rawQuery("SELECT name,id,rowid FROM media WHERE source_id=? AND kind=? AND uid=? LIMIT 1",
            arrayOf(sourceId.toString(),Kind.LIVE.name,uid)).use { c -> if(c.moveToFirst()) Triple(c.getString(0),c.getString(1),c.getLong(2)) else null } ?: return null
        val args=mutableListOf(sourceId.toString(),Kind.LIVE.name)
        val categoryFilter=if(categoryId.isNullOrBlank()) "" else {
            args.add(categoryId);args.add(categoryId)
            " AND (m.category_id=? OR EXISTS (SELECT 1 FROM media_category_memberships mc WHERE mc.source_id=m.source_id AND mc.kind=m.kind AND mc.uid=m.uid AND mc.category_id=?))"
        }
        val tieColumn=if(categoryId.isNullOrBlank()) "m.rowid" else "m.id"
        val tieValue=if(categoryId.isNullOrBlank()) current.third.toString() else current.second
        args.add(current.first);args.add(current.first);args.add(tieValue)
        return database.rawQuery("SELECT COUNT(*) FROM media m WHERE m.source_id=? AND m.kind=?$categoryFilter AND (m.name COLLATE NOCASE < ? OR (m.name COLLATE NOCASE = ? AND $tieColumn < ?))",
            args.toTypedArray()).use { c -> if(c.moveToFirst()) c.getInt(0)+1 else null }
    }
    fun mediaById(sourceId:Long,kind:Kind,id:String):MediaEntry? =
        mediaByKey(sourceId,kind,"uid",id) ?: mediaByKey(sourceId,kind,"id",id)
    private fun mediaByKey(sourceId:Long,kind:Kind,column:String,value:String):MediaEntry? = readableDatabase.rawQuery(
        "SELECT source_id,id,kind,category_id,category_name,name,url,artwork,extension,parent_id,subtitle,stalker_meta,epg_id,uid FROM media WHERE source_id=? AND kind=? AND $column=? LIMIT 1",
        arrayOf(sourceId.toString(),kind.name,value)).use {c ->
        if(!c.moveToFirst())null else MediaEntry(c.getLong(0),c.getString(1),Kind.valueOf(c.getString(2)),
            c.getString(3),c.getString(4),c.getString(5),c.getString(6)?:"",c.getString(7)?:"",
            c.getString(8)?:"",c.getString(9)?:"",c.getString(10)?:"",c.getString(11)?:"",c.getString(12)?:"",c.getString(13)?:c.getString(1))
    }
    /**
     * Finds the adjacent Live channel in the same category using the same
     * case-insensitive name/rowid order as the browse list. This is an indexed
     * keyset lookup; it does not load a large channel list into player memory.
     * direction < 0 means previous; direction > 0 means next. The list wraps.
     */
    fun mediaNeighbor(sourceId: Long, kind: Kind, uid: String, categoryId: String?, direction: Int): MediaEntry? {
        if (direction == 0) return null
        val database = readableDatabase
        val current = database.rawQuery(
            "SELECT name,id,rowid FROM media WHERE source_id=? AND kind=? AND uid=? LIMIT 1",
            arrayOf(sourceId.toString(), kind.name, uid)
        ).use { c -> if (c.moveToFirst()) Triple(c.getString(0), c.getString(1), c.getLong(2)) else null } ?: return null
        val categoryFilter = if (categoryId.isNullOrBlank()) "" else
            " AND (m.category_id=? OR EXISTS (SELECT 1 FROM media_category_memberships mc WHERE mc.source_id=m.source_id AND mc.kind=m.kind AND mc.uid=m.uid AND mc.category_id=?))"
        val baseArgs = mutableListOf(sourceId.toString(), kind.name)
        if (categoryFilter.isNotEmpty()) { baseArgs.add(categoryId!!); baseArgs.add(categoryId) }
        val forward = direction > 0
        val tieColumn = if (categoryId.isNullOrBlank()) "m.rowid" else "m.id"
        val tieValue = if (categoryId.isNullOrBlank()) current.third.toString() else current.second
        val compare = if (forward) "(m.name COLLATE NOCASE > ? OR (m.name COLLATE NOCASE = ? AND $tieColumn > ?))"
            else "(m.name COLLATE NOCASE < ? OR (m.name COLLATE NOCASE = ? AND $tieColumn < ?))"
        val order = if (forward) "m.name COLLATE NOCASE ASC,$tieColumn ASC" else "m.name COLLATE NOCASE DESC,$tieColumn DESC"
        val projection = "m.source_id,m.id,m.kind,m.category_id,m.category_name,m.name,m.url,m.artwork,m.extension,m.parent_id,m.subtitle,m.stalker_meta,m.epg_id,m.uid"
        fun read(sql: String, args: List<String>): MediaEntry? = database.rawQuery(sql, args.toTypedArray()).use { c ->
            if (!c.moveToFirst()) null else MediaEntry(c.getLong(0), c.getString(1), Kind.valueOf(c.getString(2)),
                c.getString(3), c.getString(4), c.getString(5), c.getString(6) ?: "", c.getString(7) ?: "",
                c.getString(8) ?: "", c.getString(9) ?: "", c.getString(10) ?: "", c.getString(11) ?: "",
                c.getString(12) ?: "", c.getString(13) ?: c.getString(1))
        }
        val selected = read(
            "SELECT $projection FROM media m WHERE m.source_id=? AND m.kind=?$categoryFilter AND $compare ORDER BY $order LIMIT 1",
            baseArgs + listOf(current.first, current.first, tieValue)
        )
        if (selected != null) return selected
        val wrapOrder = if (forward) "m.name COLLATE NOCASE ASC,$tieColumn ASC" else "m.name COLLATE NOCASE DESC,$tieColumn DESC"
        return read(
            "SELECT $projection FROM media m WHERE m.source_id=? AND m.kind=?$categoryFilter ORDER BY $wrapOrder LIMIT 1",
            baseArgs
        )
    }

    /** One bounded lookup supplies all favourite badges on a catalogue page. */
    fun favoriteIds(sourceId: Long, kind: Kind): Set<String> = readableDatabase.rawQuery(
        "SELECT id FROM favorites WHERE source_id=? AND kind=?",
        arrayOf(sourceId.toString(), kind.name)
    ).use { c -> buildSet { while (c.moveToNext()) add(c.getString(0)) } }

    /** Most recently added favourites across the selected local sources. */
    fun favoritesFromSources(sourceIds: List<Long>, limit: Int = 30): List<MediaEntry> {
        if (sourceIds.isEmpty()) return emptyList()
        val placeholders = sourceIds.joinToString(",") { "?" }
        val args = (sourceIds.map { it.toString() } + limit.coerceIn(1, 100).toString()).toTypedArray()
        return readableDatabase.rawQuery(
            "SELECT m.source_id,m.id,m.kind,m.category_id,m.category_name,m.name,m.url,m.artwork,m.extension,m.parent_id,m.subtitle,m.stalker_meta,m.epg_id,m.uid " +
                "FROM favorites f JOIN media m ON m.source_id=f.source_id AND m.uid=f.id AND m.kind=f.kind " +
                "WHERE m.source_id IN ($placeholders) ORDER BY f.rowid DESC LIMIT ?", args
        ).use { c ->
            buildList {
                while (c.moveToNext()) add(MediaEntry(
                    c.getLong(0), c.getString(1), Kind.valueOf(c.getString(2)), c.getString(3),
                    c.getString(4), c.getString(5), c.getString(6) ?: "", c.getString(7) ?: "",
                    c.getString(8) ?: "", c.getString(9) ?: "", c.getString(10) ?: "",
                    c.getString(11) ?: "", c.getString(12) ?: "", c.getString(13) ?: c.getString(1)
                ))
            }
        }
    }

    /** All favourites of one kind across the given sources, oldest first (the order they were added). */
    fun favoriteMedia(sourceIds: List<Long>, kind: Kind): List<MediaEntry> {
        if (sourceIds.isEmpty()) return emptyList()
        val placeholders = sourceIds.joinToString(",") { "?" }
        val args = (sourceIds.map { it.toString() } + kind.name).toTypedArray()
        return readableDatabase.rawQuery(
            "SELECT m.source_id,m.id,m.kind,m.category_id,m.category_name,m.name,m.url,m.artwork,m.extension,m.parent_id,m.subtitle,m.stalker_meta,m.epg_id,m.uid " +
                "FROM favorites f JOIN media m ON m.source_id=f.source_id AND m.uid=f.id AND m.kind=f.kind " +
                "WHERE m.source_id IN ($placeholders) AND f.kind=? ORDER BY f.rowid", args
        ).use { c ->
            buildList {
                while (c.moveToNext()) add(MediaEntry(
                    c.getLong(0), c.getString(1), Kind.valueOf(c.getString(2)), c.getString(3),
                    c.getString(4), c.getString(5), c.getString(6) ?: "", c.getString(7) ?: "",
                    c.getString(8) ?: "", c.getString(9) ?: "", c.getString(10) ?: "",
                    c.getString(11) ?: "", c.getString(12) ?: "", c.getString(13) ?: c.getString(1)
                ))
            }
        }
    }

    /** Favourite uids per (source, kind), for screens that check many titles at once. */
    fun favorite(m: MediaEntry): Boolean = readableDatabase.rawQuery("SELECT 1 FROM favorites WHERE source_id=? AND id=? AND kind=?",arrayOf(m.sourceId.toString(),m.uid,m.kind.name)).use { it.moveToFirst() }
    fun toggleFavorite(m: MediaEntry): Boolean {
        if (favorite(m)) { writableDatabase.delete("favorites","source_id=? AND id=? AND kind=?",arrayOf(m.sourceId.toString(),m.uid,m.kind.name));return false }
        writableDatabase.insertWithOnConflict("favorites",null,ContentValues().apply { put("source_id",m.sourceId);put("id",m.uid);put("kind",m.kind.name) },SQLiteDatabase.CONFLICT_IGNORE)
        return true
    }
}

private val MOVIE_WORDS=setOf("MOVIE","MOVIES","FILM","FILMS","CINEMA","PELICULAS","FILMES")
private val SERIES_WORDS=setOf("SERIES","SERIAL","SERIALS","SHOW","SHOWS","SEASON","SEASONS","TVSHOWS","WEBSERIES")

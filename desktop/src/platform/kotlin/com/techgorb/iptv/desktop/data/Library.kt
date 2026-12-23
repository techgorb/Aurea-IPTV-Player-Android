package com.techgorb.iptv.desktop.data

import com.techgorb.iptv.nativeapp.data.CatalogImportStore
import com.techgorb.iptv.nativeapp.data.CatalogSchema
import com.techgorb.iptv.nativeapp.data.Category
import com.techgorb.iptv.nativeapp.data.EpgProgram
import com.techgorb.iptv.nativeapp.data.KeyValueStore
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.SecretStore
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import com.techgorb.iptv.nativeapp.provider.StalkerVodRoute
import com.techgorb.iptv.nativeapp.data.SpellingMatch
import org.sqlite.SQLiteConfig
import java.io.File
import java.sql.Connection
import java.sql.ResultSet
import java.util.Properties

// Rating and year out of the provider's own details, as in Android's CatalogDatabase. Unknown = -1, sorted last.
private const val RATING_SQL = "(CASE WHEN instr(m.stalker_meta,'\"rating\":\"')>0 THEN CAST(substr(m.stalker_meta,instr(m.stalker_meta,'\"rating\":\"')+10,5) AS REAL) " +
    "WHEN instr(m.stalker_meta,'\"rating\":')>0 THEN CAST(substr(m.stalker_meta,instr(m.stalker_meta,'\"rating\":')+9,5) AS REAL) " +
    "WHEN instr(m.stalker_meta,'\"rating_imdb\":\"')>0 THEN CAST(substr(m.stalker_meta,instr(m.stalker_meta,'\"rating_imdb\":\"')+15,5) AS REAL) ELSE -1 END)"
private const val YEAR_SQL = "(CASE WHEN instr(m.stalker_meta,'\"year\":\"')>0 THEN CAST(substr(m.stalker_meta,instr(m.stalker_meta,'\"year\":\"')+8,4) AS INTEGER) " +
    "WHEN instr(m.stalker_meta,'\"year\":')>0 THEN CAST(substr(m.stalker_meta,instr(m.stalker_meta,'\"year\":')+7,4) AS INTEGER) " +
    "WHEN instr(m.stalker_meta,'\"release_date\":\"')>0 THEN CAST(substr(m.stalker_meta,instr(m.stalker_meta,'\"release_date\":\"')+16,4) AS INTEGER) " +
    "WHEN instr(m.name,'(20')>0 THEN CAST(substr(m.name,instr(m.name,'(20')+1,4) AS INTEGER) " +
    "WHEN instr(m.name,'(19')>0 THEN CAST(substr(m.name,instr(m.name,'(19')+1,4) AS INTEGER) ELSE -1 END)"

enum class TitleSort(val label: String, internal val sql: String) {
    NAME("A–Z", "m.name COLLATE NOCASE,m.rowid"),
    NAME_DESC("Z–A", "m.name COLLATE NOCASE DESC,m.rowid DESC"),
    NEWEST("Newly added", "CASE WHEN m.provider_added_at>0 THEN 1 ELSE 0 END DESC,m.provider_added_at DESC,m.rowid DESC"),
    /** Titles without a date come last here too. */
    OLDEST("Oldest added", "CASE WHEN m.provider_added_at>0 THEN 1 ELSE 0 END DESC,m.provider_added_at,m.rowid"),
    RATING("Top rated", "$RATING_SQL DESC,m.name COLLATE NOCASE"),
    YEAR("Release year", "$YEAR_SQL DESC,m.name COLLATE NOCASE"),
}

/**
 * The saved sources, channels, movies and series: the Android database's tables in one file.
 * One connection writes and another reads, so browsing never waits for a source that is loading.
 * Never call it on the UI thread.
 */
class Library(file: File, private val secrets: SecretStore, settings: KeyValueStore) : CatalogImportStore, AutoCloseable {
    private val addresses = AddressCipher(settings, secrets)
    private val writeLock = Any()
    private val readLock = Any()
    private val writer: Connection
    private val reader: Connection
    @Volatile private var saved: List<Source>? = null

    init {
        val address = "jdbc:sqlite:${file.absolutePath}"
        val options = SQLiteConfig().apply {
            setJournalMode(SQLiteConfig.JournalMode.WAL)
            setSynchronous(SQLiteConfig.SynchronousMode.NORMAL)
            setBusyTimeout(10_000)
        }.toProperties()
        // Asking the driver itself avoids a search through every file of the packaged app.
        val driver = org.sqlite.JDBC()
        writer = driver.connect(address, options as Properties)
        try {
            when (val version = writer.number("PRAGMA user_version").toInt()) {
                0 -> writer.transaction {
                    createStatement().use { s -> CatalogSchema.CREATE.forEach(s::execute); s.execute("PRAGMA user_version=${CatalogSchema.VERSION}") }
                }
                CatalogSchema.VERSION -> Unit
                else -> error("The library was saved by another version of Aurea ($version)")
            }
            // Left over when Aurea was closed while a source was loading.
            writer.transaction { run("DELETE FROM scan_media_memberships"); run("DELETE FROM scan_media") }
            reader = driver.connect(address, options)
        } catch (error: Throwable) {
            writer.close()
            throw error
        }
    }

    private fun <T> read(work: Connection.() -> T): T = synchronized(readLock) { reader.work() }
    private fun <T> write(work: Connection.() -> T): T = synchronized(writeLock) { writer.transaction(work) }

    override fun close() {
        synchronized(readLock) { reader.close() }
        synchronized(writeLock) { writer.close() }
    }

    // ---- Sources. The server, user name, password and MAC address are all stored encrypted. ----

    fun sources(): List<Source> = saved ?: read {
        list("SELECT id,name,type,server,username,password,mac,m3u_mode FROM sources ORDER BY id") { r ->
            var unreadable = false
            fun secret(column: Int) = runCatching { secrets.decrypt(r.getString(column).orEmpty()) }.getOrElse { unreadable = true; "" }
            Source(r.getLong(1), r.getString(2), SourceType.valueOf(r.getString(3)), secret(4), secret(5), secret(6), secret(7),
                r.getString(8) ?: "auto").let { if (unreadable) it.copy(credentialRecoveryNeeded = true) else it }
        }
    }.also { saved = it }

    /** Adds the source, or changes the saved one with the same id. Returns it with its id. */
    fun save(source: Source): Source {
        val hidden = listOf(source.server, source.username, source.password, source.mac).map(secrets::encrypt)
        val id = write {
            val values = arrayOf<Any?>(source.name, source.type.name, *hidden.toTypedArray(), source.m3uMode, source.followRedirects, source.allowInsecureHttp)
            if (source.id == 0L) {
                run("INSERT INTO sources(name,type,server,username,password,mac,m3u_mode,follow_redirects,allow_insecure_http) VALUES(?,?,?,?,?,?,?,?,?)", *values)
                number("SELECT last_insert_rowid()")
            } else {
                check(run("UPDATE sources SET name=?,type=?,server=?,username=?,password=?,mac=?,m3u_mode=?,follow_redirects=?,allow_insecure_http=? WHERE id=?", *values, source.id) == 1) {
                    "Saved source not found; no changes were made"
                }
                source.id
            }
        }
        saved = null
        return source.copy(id = id, credentialRecoveryNeeded = false)
    }

    /** Encrypts the logins again that were saved in an earlier way. What can't be read here stays as it is. Returns how many changed. */
    fun moveSecrets(settings: KeyValueStore, isCurrent: (String) -> Boolean): Int {
        fun again(text: String): String? = if (isCurrent(text)) null else runCatching { secrets.encrypt(secrets.decrypt(text)) }.getOrNull()
        var moved = 0
        val rows = read { list("SELECT id,server,username,password,mac FROM sources") { r -> r.getLong(1) to (2..5).map { r.getString(it).orEmpty() } } }
        for ((id, old) in rows) {
            val new = old.map(::again)
            if (new.any { it != null }) { write { run("UPDATE sources SET server=?,username=?,password=?,mac=? WHERE id=?", *new.mapIndexed { i, text -> text ?: old[i] }.toTypedArray(), id) }; moved++ }
        }
        for (name in rows.flatMap { (id, _) -> listOf("source.$id.guide", "source.$id.guide_found") } + AddressCipher.SETTING + Tmdb.KEY + Downloads.KEY)
            again(settings.getString(name))?.let { settings.put(name, it); moved++ }
        if (moved > 0) saved = null
        return moved
    }

    fun remove(sourceId: Long) {
        write {
            run("DELETE FROM media_search WHERE rowid IN (SELECT rowid FROM media WHERE source_id=?)", sourceId)
            CatalogSchema.SOURCE_TABLES.forEach { run("DELETE FROM $it WHERE source_id=?", sourceId) }
            run("DELETE FROM sources WHERE id=?", sourceId)
        }
        scans.incrementAndGet()
        saved = null
    }

    // ---- Browsing ----

    override fun count(sourceId: Long, kind: Kind): Int =
        read { number("SELECT COUNT(*) FROM media WHERE source_id=? AND kind=?", sourceId, kind.name).toInt() }

    /** Channels, movies or shows; the saved episodes of a show don't count. */
    fun countTitles(sourceId: Long, kind: Kind): Int =
        read { number("SELECT COUNT(*) FROM media WHERE source_id=? AND kind=? AND $NOT_AN_EPISODE", sourceId, kind.name).toInt() }

    fun countTitles(sourceId: Long, kind: Kind, categoryId: String): Int = read {
        number("""SELECT COUNT(*) FROM media_category_memberships c JOIN media m ON m.source_id=c.source_id AND m.kind=c.kind AND m.uid=c.uid
            WHERE c.source_id=? AND c.kind=? AND c.category_id=? AND $NOT_AN_EPISODE""", sourceId, kind.name, categoryId).toInt()
    }

    /** The categories that have something in them, with how many titles, in the provider's spelling. */
    fun categories(sourceId: Long, kind: Kind): List<Pair<Category, Int>> = read {
        list(
            """SELECT c.category_id, COALESCE(v.name, MAX(c.category_name)), COUNT(*)
               FROM media_category_memberships c
               LEFT JOIN vod_categories v ON v.source_id=c.source_id AND v.kind=c.kind AND v.id=c.category_id
               WHERE c.source_id=? AND c.kind=? GROUP BY c.category_id""", sourceId, kind.name
        ) { Category(it.getString(1), it.getString(2).orEmpty().ifBlank { "Other" }, kind, sourceId) to it.getInt(3) }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.first.name })
    }

    /**
     * One page of titles, sorted as on Android; [asLoaded] = in the order they came, where new ones only ever
     * follow at the end. With [search], every typed word has to be in the name.
     */
    fun titles(sourceId: Long, kind: Kind, categoryId: String? = null, limit: Int = 300, offset: Int = 0, asLoaded: Boolean = false,
               sort: TitleSort = TitleSort.NAME, search: String = ""): List<MediaEntry> = read {
        val words = search.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(8)
        val filter = NOT_AN_EPISODE + " AND m.name LIKE ? ESCAPE '\\'".repeat(words.size)
        val args = words.map { "%" + it.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%" } + listOf<Any>(limit, offset)
        val order = if (asLoaded) (if (categoryId == null) "m.rowid" else "c.rowid") else sort.sql
        if (categoryId == null) list("SELECT $COLUMNS FROM media m WHERE source_id=? AND kind=? AND $filter ORDER BY $order LIMIT ? OFFSET ?",
            sourceId, kind.name, *args.toTypedArray(), row = ::entry)
        else list("""SELECT $COLUMNS FROM media_category_memberships c JOIN media m ON m.source_id=c.source_id AND m.kind=c.kind AND m.uid=c.uid
            WHERE c.source_id=? AND c.kind=? AND c.category_id=? AND $filter ORDER BY $order LIMIT ? OFFSET ?""",
            sourceId, kind.name, categoryId, *args.toTypedArray(), row = ::entry)
    }

    /** Titles with another spelling of [term], for when the exact search finds little. */
    fun similar(sourceId: Long, kind: Kind, categoryId: String?, term: String): List<MediaEntry> {
        val wanted = SpellingMatch.words(term).take(4)
        if (wanted.isEmpty()) return emptyList()
        val patterns = wanted.flatMap { w -> w.toCharArray().joinToString("%").let { listOf("$it%", "% $it%") } }
        val inside = if (categoryId == null) "" else "AND EXISTS (SELECT 1 FROM media_category_memberships c WHERE c.source_id=m.source_id AND c.kind=m.kind AND c.uid=m.uid AND c.category_id=?)"
        return read { list("SELECT $COLUMNS FROM media m WHERE source_id=? AND kind=? AND $NOT_AN_EPISODE $inside" + " AND (m.name LIKE ? OR m.name LIKE ?)".repeat(wanted.size) + " LIMIT 600",
            sourceId, kind.name, *listOfNotNull(categoryId).toTypedArray(), *patterns.toTypedArray(), row = ::entry) }
            .filter { SpellingMatch.matches(it.name, wanted) }.take(60)
    }

    /** One saved title by its id, however old the list on screen is. */
    fun title(sourceId: Long, kind: Kind, uid: String): MediaEntry? =
        read { list("SELECT $COLUMNS FROM media m WHERE source_id=? AND kind=? AND uid=?", sourceId, kind.name, uid, row = ::entry) }.firstOrNull()

    /** The saved episodes of a show. Playlists use the show's name as [parent], and the category tells shows with one name apart. */
    fun episodes(sourceId: Long, parent: String, categoryId: String? = null): List<MediaEntry> = read {
        if (categoryId == null) list("SELECT $COLUMNS FROM media m WHERE source_id=? AND kind='SERIES' AND parent_id=? ORDER BY rowid", sourceId, parent, row = ::entry)
        else list("""SELECT $COLUMNS FROM media m WHERE source_id=? AND kind='SERIES' AND parent_id=? AND (category_id=? OR EXISTS
            (SELECT 1 FROM media_category_memberships c WHERE c.source_id=m.source_id AND c.kind=m.kind AND c.uid=m.uid AND c.category_id=?)) ORDER BY rowid""",
            sourceId, parent, categoryId, categoryId, row = ::entry)
    }

    /** The show that an episode belongs to. */
    fun show(sourceId: Long, id: String): MediaEntry? =
        read { list("SELECT $COLUMNS FROM media m WHERE source_id=? AND kind='SERIES' AND id=? AND $NOT_AN_EPISODE LIMIT 1", sourceId, id, row = ::entry) }.firstOrNull()

    /** Counts up when a source was loaded again or removed: ids and rows can be others then. */
    val scans = java.util.concurrent.atomic.AtomicInteger()
    class NameRow(val row: Long, val sourceId: Long, val kind: String, val uid: String, val name: String, val meta: String)
    /** Movies and series in the order they came, for an index of their names. */
    fun names(after: Long, limit: Int): List<NameRow> = read {
        list("SELECT rowid,source_id,kind,uid,name,stalker_meta FROM media WHERE rowid>? AND kind<>'LIVE' AND $NOT_AN_EPISODE ORDER BY rowid LIMIT ?", after, limit) {
            NameRow(it.getLong(1), it.getLong(2), it.getString(3), it.getString(4) ?: "", it.getString(5), it.getString(6).orEmpty())
        }
    }

    // ---- Favourites ----

    fun favourites(): Set<String> = read { list("SELECT source_id,kind,id FROM favorites") { favouriteKey(it.getLong(1), Kind.valueOf(it.getString(2)), it.getString(3)) } }.toSet()

    fun favourites(kind: Kind, sourceIds: List<Long>): List<MediaEntry> = read {
        list("SELECT $COLUMNS FROM favorites f JOIN media m ON m.source_id=f.source_id AND m.kind=f.kind AND m.uid=f.id WHERE f.kind=? ORDER BY m.name COLLATE NOCASE,m.rowid", kind.name, row = ::entry)
    }.filter { it.sourceId in sourceIds }

    fun setFavourite(item: MediaEntry, on: Boolean) { write {
        run(if (on) "INSERT OR IGNORE INTO favorites(source_id,kind,id) VALUES(?,?,?)" else "DELETE FROM favorites WHERE source_id=? AND kind=? AND id=?", item.sourceId, item.kind.name, item.uid)
    } }

    /** The keys of all titles in these categories. */
    fun inCategories(categories: List<HiddenEntry>): Set<String> = if (categories.isEmpty()) emptySet() else read {
        categories.flatMapTo(HashSet()) { c -> list("SELECT uid FROM media_category_memberships WHERE source_id=? AND kind=? AND category_id=?", c.sourceId, c.kind.name, c.id) { favouriteKey(c.sourceId, c.kind, it.getString(1)) } }
    }

    // ---- TV guide ----

    /** Programmes that overlap the time from [from] to [to]. */
    fun programmes(sourceId: Long, channelId: String, from: Long, to: Long): List<EpgProgram> = read {
        list("SELECT start_ms,end_ms,title,description FROM epg_programs WHERE source_id=? AND channel_id=? AND end_ms>? AND start_ms<? ORDER BY start_ms LIMIT 400", sourceId, channelId, from, to) {
            EpgProgram(channelId, it.getLong(1), it.getLong(2), it.getString(3).orEmpty(), it.getString(4).orEmpty())
        }
    }

    /** Asked within the last ten minutes. */
    fun guideFresh(sourceId: Long, channelId: String): Boolean = read {
        System.currentTimeMillis() - number("SELECT checked_ms FROM epg_checks WHERE source_id=? AND channel_id=?", sourceId, channelId) in 0..600_000
    }

    /** What the provider says about one channel. Nothing doesn't replace something. */
    fun putGuide(sourceId: Long, channelId: String, programmes: List<EpgProgram>) { write {
        if (programmes.isNotEmpty()) run("DELETE FROM epg_programs WHERE source_id=? AND channel_id=?", sourceId, channelId)
        programmes.take(150).forEach { run("INSERT OR REPLACE INTO epg_programs(source_id,channel_id,start_ms,end_ms,title,description) VALUES(?,?,?,?,?,?)", sourceId, channelId, it.startMs, it.endMs, it.title, it.description) }
        run("INSERT OR REPLACE INTO epg_checks(source_id,channel_id,checked_ms) VALUES(?,?,?)", sourceId, channelId, System.currentTimeMillis())
    } }

    /** For private text kept outside the library, such as a guide's address. */
    fun seal(text: String): String = secrets.encrypt(text)
    fun unseal(text: String): String = runCatching { secrets.decrypt(text) }.getOrDefault("")

    // ---- Stalker portals: categories first, titles as they are looked at ----

    /** The categories in the portal's order, with how many titles the portal says are in them (0 = not known). */
    fun portalCategories(sourceId: Long, kind: Kind): List<Pair<Category, Int>> = read {
        list("""SELECT v.id,v.name,COALESCE((SELECT total FROM vod_category_totals t WHERE t.source_id=v.source_id AND t.module=v.kind AND t.category_id=v.id),0)
            FROM vod_categories v WHERE v.source_id=? AND v.kind=? ORDER BY v.rowid""", sourceId, kind.name) { Category(it.getString(1), it.getString(2), kind, sourceId) to it.getInt(3) }
    }

    fun categoryNames(sourceId: Long): Map<String, String> =
        read { list("SELECT id,name FROM vod_categories WHERE source_id=? AND kind<>'LIVE'", sourceId) { it.getString(1) to it.getString(2) } }.toMap()

    fun putPortalCategories(sourceId: Long, kind: Kind, categories: List<Category>) = write {
        run("DELETE FROM vod_categories WHERE source_id=? AND kind=?", sourceId, kind.name)
        if (categories.isNotEmpty()) putCategories(sourceId, kind, categories)
    }

    fun portalTotal(sourceId: Long, kind: Kind, category: String): Int =
        read { list("SELECT total FROM vod_category_totals WHERE source_id=? AND module=? AND category_id=?", sourceId, kind.name, category) { it.getInt(1) } }.firstOrNull() ?: 0

    /** All categories together: a title can be in several of them, so this is an estimate. */
    fun portalEstimate(sourceId: Long, kind: Kind): Int =
        read { number("SELECT COALESCE(SUM(t.total),0) FROM vod_category_totals t JOIN vod_categories v ON v.source_id=t.source_id AND v.kind=t.module AND v.id=t.category_id WHERE t.source_id=? AND t.module=? AND t.category_id NOT IN ('*','0')", sourceId, kind.name).toInt() }

    fun putPortalTotal(sourceId: Long, kind: Kind, category: String, total: Int) {
        if (total > 0) write { run("INSERT OR REPLACE INTO vod_category_totals(source_id,module,category_id,total,kind_hint) VALUES(?,?,?,?,?)", sourceId, kind.name, category, total, kind.name) }
    }

    /** The last page that was loaded of a category, and whether that was all. */
    fun pageProgress(sourceId: Long, kind: Kind, category: String): Pair<Int, Boolean> =
        read { list("SELECT last_page,finished FROM vod_page_progress WHERE source_id=? AND kind=? AND category_id=?", sourceId, kind.name, category) { it.getInt(1) to (it.getInt(2) != 0) } }.firstOrNull() ?: (0 to false)

    /** A refreshed portal is read from the first page again; the titles seen before stay. */
    fun clearPortalProgress(sourceId: Long) { write {
        run("DELETE FROM vod_page_progress WHERE source_id=?", sourceId)
        run("DELETE FROM vod_category_totals WHERE source_id=?", sourceId)
    } }

    /** Adds or updates titles without changing their place in the list. Returns the kinds of the new ones. */
    fun putPortalTitles(items: List<MediaEntry>): List<Kind> = if (items.isEmpty()) emptyList() else withCategoryNames(items).let { named -> write {
        val fresh = mutableListOf<Kind>()
        for (m in named) {
            val changed = run("""UPDATE media SET id=?,category_id=?,category_name=?,name=?,url=?,artwork=?,stalker_meta=? WHERE source_id=? AND kind=? AND uid=?""",
                m.id, m.categoryId, m.categoryName, m.name, addresses.seal(m.url), m.artwork, m.stalkerMeta, m.sourceId, m.kind.name, m.uid)
            if (changed == 0) {
                run("INSERT INTO media(source_id,$DATA_COLUMNS) VALUES(${List(15) { "?" }.joinToString(",")})", m.sourceId, m.id, m.kind.name, m.categoryId, m.categoryName, m.name,
                    addresses.seal(m.url), m.artwork, m.extension, m.parentId, m.subtitle, m.stalkerMeta, m.epgId, m.uid, m.providerAddedAt)
                run("INSERT INTO media_search(rowid,source_id,kind,uid,name) VALUES(last_insert_rowid(),?,?,?,?)", m.sourceId, m.kind.name, m.uid, m.name)
            }
            var placed = 0
            for (category in (listOf(m.categoryId) + m.extraCategoryIds).distinct()) if (category.isNotBlank() && category != "0" && category != "*")
                placed += run("INSERT OR IGNORE INTO media_category_memberships(source_id,kind,uid,category_id,category_name) VALUES(?,?,?,?,?)",
                    m.sourceId, m.kind.name, m.uid, category, if (category == m.categoryId) m.categoryName else "")
            if (changed == 0 || placed > 0) fresh += m.kind
        }
        fresh
    } }

    /** A portal's search gives only the number of a category, which then reads "Group 93". */
    fun withCategoryNames(items: List<MediaEntry>): List<MediaEntry> {
        fun number(m: MediaEntry) = StalkerVodRoute.decode(m.categoryId).second
        fun nameless(m: MediaEntry) = m.categoryName == "Group ${number(m)}"
        val names = items.filter(::nameless).map { it.sourceId }.distinct().associateWith { id -> categoryNames(id).let { all -> all to all.entries.associate { StalkerVodRoute.decode(it.key).second to it.value } } }
        return items.map { m -> if (!nameless(m)) m else names.getValue(m.sourceId).let { (exact, byNumber) -> m.copy(categoryName = exact[m.categoryId] ?: byNumber[number(m)] ?: "") } }
    }

    /** Names the titles that were saved with only a number. */
    fun repairCategoryNames(sourceId: Long) {
        val wrong = read { list("SELECT DISTINCT category_id,category_name FROM media WHERE source_id=? AND kind<>'LIVE' AND category_name LIKE 'Group %'", sourceId) { MediaEntry(sourceId, "", Kind.MOVIE, it.getString(1), it.getString(2), "") } }
        val right = withCategoryNames(wrong)
        if (right != wrong) write { wrong.zip(right).forEach { (old, new) ->
            if (old != new) run("UPDATE media SET category_name=? WHERE source_id=? AND kind<>'LIVE' AND category_id=? AND category_name=?", new.categoryName, sourceId, old.categoryId, old.categoryName)
        } }
    }

    /** Replaces the saved episodes of one show by the provider's list. */
    fun putEpisodes(sourceId: Long, parent: String, episodes: List<MediaEntry>) {
        if (episodes.isEmpty()) return
        write {
            run("DELETE FROM media WHERE source_id=? AND kind='SERIES' AND parent_id=?", sourceId, parent)
            prepareStatement("INSERT OR REPLACE INTO media(source_id,$DATA_COLUMNS) VALUES(${List(15) { "?" }.joinToString(",")})").use { s ->
                episodes.filter { it.parentId == parent }.forEach { m ->
                    s.bind(m.sourceId, m.id, m.kind.name, m.categoryId, m.categoryName, m.name, addresses.seal(m.url), m.artwork, m.extension,
                        m.parentId, m.subtitle, m.stalkerMeta, m.epgId, m.uid, m.providerAddedAt).addBatch()
                }
                s.executeBatch()
            }
        }
    }

    override fun liveChannels(sourceId: Long, limit: Int, offset: Int) = titles(sourceId, Kind.LIVE, limit = limit, offset = offset)

    override fun mediaNames(sourceId: Long, kind: Kind, limit: Int): List<String> =
        read { list("SELECT name FROM media WHERE source_id=? AND kind=? LIMIT ?", sourceId, kind.name, limit) { it.getString(1) } }

    private fun entry(r: ResultSet) = MediaEntry(
        r.getLong(1), r.getString(2), Kind.valueOf(r.getString(3)), r.getString(4), r.getString(5), r.getString(6),
        addresses.open(r.getString(7).orEmpty()), r.getString(8).orEmpty(), r.getString(9).orEmpty(), r.getString(10).orEmpty(), r.getString(11).orEmpty(),
        r.getString(12).orEmpty(), r.getString(13).orEmpty(), r.getString(14) ?: r.getString(2)
    )

    // ---- Loading a source ----

    override fun putLiveCategories(sourceId: Long, categories: List<Category>) {
        if (categories.isEmpty()) return
        write {
            run("DELETE FROM vod_categories WHERE source_id=? AND kind='LIVE'", sourceId)
            putCategories(sourceId, Kind.LIVE, categories)
        }
    }

    override fun putVodCategories(sourceId: Long, kind: Kind, categories: List<Category>) {
        if (categories.isNotEmpty()) write { putCategories(sourceId, kind, categories) }
    }

    private fun Connection.putCategories(sourceId: Long, kind: Kind, categories: List<Category>) =
        prepareStatement("INSERT OR REPLACE INTO vod_categories(source_id,kind,id,name) VALUES(?,?,?,?)").use { s ->
            categories.forEach { s.bind(sourceId, kind.name, it.id, it.name).addBatch() }
            s.executeBatch()
        }

    override fun putVodPageProgress(sourceId: Long, kind: Kind, category: String, page: Int, finished: Boolean) {
        write {
            run("""INSERT INTO vod_page_progress(source_id,kind,category_id,last_page,finished) VALUES(?,?,?,?,?)
                ON CONFLICT(source_id,kind,category_id) DO UPDATE SET last_page=excluded.last_page,finished=excluded.finished
                WHERE excluded.last_page>=last_page""", sourceId, kind.name, category, page, finished)
        }
    }

    override fun putScanMedia(session: String, items: List<MediaEntry>) {
        if (items.isEmpty()) return
        write {
            // A title seen again in another category keeps its place and its date.
            prepareStatement("""INSERT INTO scan_media(session,source_id,$DATA_COLUMNS) VALUES(${List(16) { "?" }.joinToString(",")})
                ON CONFLICT(session,source_id,uid,kind) DO UPDATE SET id=excluded.id,category_id=excluded.category_id,
                category_name=excluded.category_name,name=excluded.name,url=excluded.url,artwork=excluded.artwork,extension=excluded.extension,
                parent_id=excluded.parent_id,subtitle=excluded.subtitle,stalker_meta=excluded.stalker_meta,epg_id=excluded.epg_id,
                provider_added_at=CASE WHEN excluded.provider_added_at>0 THEN excluded.provider_added_at ELSE provider_added_at END""").use { s ->
                items.forEach { m ->
                    s.bind(session, m.sourceId, m.id, m.kind.name, m.categoryId, m.categoryName, m.name, addresses.seal(m.url), m.artwork, m.extension,
                        m.parentId, m.subtitle, m.stalkerMeta, m.epgId, m.uid, m.providerAddedAt).addBatch()
                }
                s.executeBatch()
            }
            prepareStatement("INSERT OR IGNORE INTO scan_media_memberships(session,source_id,kind,uid,category_id,category_name) VALUES(?,?,?,?,?,?)").use { s ->
                for (m in items) for (category in (listOf(m.categoryId) + m.extraCategoryIds).distinct()) {
                    if (category.isBlank() || category == "0" || category == "*") continue
                    s.bind(session, m.sourceId, m.kind.name, m.uid, category, if (category == m.categoryId) m.categoryName else "").addBatch()
                }
                s.executeBatch()
            }
        }
    }

    override fun commitScan(session: String, sourceId: Long, kinds: Set<Kind>) {
        val playlist = sources().any { it.id == sourceId && it.type == SourceType.M3U }
        write {
            if (playlist) moveFavourites(session, sourceId)
            for (kind in kinds) {
                run("DELETE FROM media_search WHERE rowid IN (SELECT rowid FROM media WHERE source_id=? AND kind=?)", sourceId, kind.name)
                run("DELETE FROM media WHERE source_id=? AND kind=?", sourceId, kind.name)
                run("DELETE FROM media_category_memberships WHERE source_id=? AND kind=?", sourceId, kind.name)
            }
            for (kind in kinds) {
                run("INSERT INTO media(source_id,$DATA_COLUMNS) SELECT source_id,$DATA_COLUMNS FROM scan_media WHERE session=? AND source_id=? AND kind=?", session, sourceId, kind.name)
                run("INSERT INTO media_search(rowid,source_id,kind,uid,name) SELECT rowid,source_id,kind,uid,name FROM media WHERE source_id=? AND kind=?", sourceId, kind.name)
                run("""INSERT OR IGNORE INTO media_category_memberships(source_id,kind,uid,category_id,category_name)
                    SELECT source_id,kind,uid,category_id,category_name FROM scan_media_memberships WHERE session=? AND source_id=? AND kind=?""",
                    session, sourceId, kind.name)
            }
            clearScan(session)
        }
        scans.incrementAndGet()
    }

    /** A playlist entry's id can change between refreshes: favourites follow the entry with the same name and address. */
    private fun Connection.moveFavourites(session: String, sourceId: Long) {
        list("""SELECT f.kind,f.id,o.url,n.uid,n.url FROM favorites f
            JOIN media o ON o.source_id=f.source_id AND o.kind=f.kind AND o.uid=f.id
            JOIN scan_media n ON n.session=? AND n.source_id=o.source_id AND n.kind=o.kind AND n.name=o.name COLLATE NOCASE
            WHERE f.source_id=? AND n.uid<>o.uid""", session, sourceId) { r -> List(5) { r.getString(it + 1).orEmpty() } }
            .filter { (_, _, old, _, new) -> addresses.open(old).substringBefore('?') == addresses.open(new).substringBefore('?') }
            .groupBy { (kind, old) -> kind to old }
            // Two entries that both fit: better no favourite moved than the wrong one.
            .forEach { (favourite, matches) ->
                val new = matches.singleOrNull()?.get(3) ?: return@forEach
                run("INSERT OR IGNORE INTO favorites(source_id,id,kind) VALUES(?,?,?)", sourceId, new, favourite.first)
                run("DELETE FROM favorites WHERE source_id=? AND kind=? AND id=?", sourceId, favourite.first, favourite.second)
            }
    }

    override fun abortScan(session: String) = write { clearScan(session) }

    private fun Connection.clearScan(session: String) {
        run("DELETE FROM scan_media_memberships WHERE session=?", session)
        run("DELETE FROM scan_media WHERE session=?", session)
    }

    // ---- TV guide ----

    override fun replaceEpgFeed(sourceId: Long, entries: List<EpgProgram>) {
        write {
            run("DELETE FROM epg_programs WHERE source_id=?", sourceId)
            run("DELETE FROM epg_checks WHERE source_id=?", sourceId)
            prepareStatement("INSERT OR REPLACE INTO epg_programs(source_id,channel_id,start_ms,end_ms,title,description) VALUES(?,?,?,?,?,?)").use { s ->
                entries.forEach { s.bind(sourceId, it.channelId, it.startMs, it.endMs, it.title, it.description).addBatch() }
                s.executeBatch()
            }
        }
    }

    companion object {
        fun favouriteKey(sourceId: Long, kind: Kind, uid: String) = "$sourceId:$kind:$uid"
        private const val DATA_COLUMNS = "id,kind,category_id,category_name,name,url,artwork,extension,parent_id,subtitle,stalker_meta,epg_id,uid,provider_added_at"
        private const val COLUMNS = "m.source_id,m.id,m.kind,m.category_id,m.category_name,m.name,m.url,m.artwork,m.extension,m.parent_id,m.subtitle,m.stalker_meta,m.epg_id,m.uid"
        private const val NOT_AN_EPISODE = "(parent_id IS NULL OR parent_id='')"
    }
}

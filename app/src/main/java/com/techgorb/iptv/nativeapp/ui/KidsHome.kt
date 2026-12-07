package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.ProfileStore
import com.techgorb.iptv.nativeapp.data.ProviderTitleLookup
import com.techgorb.iptv.nativeapp.data.TmdbClient
import com.techgorb.iptv.nativeapp.data.TmdbSettings
import com.techgorb.iptv.nativeapp.data.CatalogDatabase
import org.json.JSONArray
import org.json.JSONObject

/**
 * Home for a Kids profile: only children's content.
 *  - Always: the provider's own kids / cartoon / animation / family categories
 *    (names recognised in several languages), for movies, series and channels.
 *  - With TMDB: rows of family, animated and kids titles from TMDB's genres and age
 *    ratings, limited to what your sources have, and titles TMDB lists as horror,
 *    thriller or crime are left out of the provider rows.
 * Adult content is hidden on top of this by the Kids profile filter everywhere.
 */
object KidsHome {
    data class Rail(val title: String, val entries: List<MediaEntry>)

    private val kidsWords = Regex("(?i)(?<![\\p{L}\\p{N}])(kids?|kid's|children'?s?|child|cartoons?|toons?|animation|animated|animes? kids|" +
        "family|families|disney|pixar|dreamworks|nick(?:elodeon)?|nick ?jr|cartoon ?network|cbeebies|cbbc|boomerang|baby ?tv|babies|baby|" +
        "toddlers?|preschool|junior|jr|enfants?|jeunesse|dessins? anim[eé]s|infantil(?:es)?|kinder|kinderen|kids ?tv|ni[nñ]os|bambini|" +
        "desenhos|dibujos|animados|[çc]ocuk|[çc]izgi film|bajki|dla dzieci|детские|мультфильмы|мульт|أطفال|كرتون|बच्चों|कार्टून|बच्चे)(?![\\p{L}\\p{N}])")
    private val notForKids = Regex("(?i)horror|thriller|crime|war|erotic|terror|krimi")

    fun looksKids(text: String) = text.isNotBlank() && kidsWords.containsMatchIn(text) && !ProfileStore.looksAdult(text)

    @Volatile private var memo: Triple<String, Long, List<Rail>>? = null

    /** Rows from the provider's kids categories. DB only; kept 10 minutes so Home stays instant. */
    fun providerRails(context: Context, db: CatalogDatabase, sourceIds: List<Long>): List<Rail> {
        val k = key(sourceIds)
        memo?.let { (mk, at, rails) -> if (mk == k && System.currentTimeMillis() - at < 10 * 60_000L) return rails }
        return buildProviderRails(context, db, sourceIds).also { memo = Triple(k, System.currentTimeMillis(), it) }
    }

    private fun buildProviderRails(context: Context, db: CatalogDatabase, sourceIds: List<Long>): List<Rail> {
        val rails = ArrayList<Rail>()
        val perCategory = ArrayList<Rail>()
        for ((kind, label) in listOf(Kind.MOVIE to "Kids movies", Kind.SERIES to "Kids series", Kind.LIVE to "Kids channels")) {
            val buckets = ArrayList<List<MediaEntry>>()
            for (sourceId in sourceIds) {
                val categories = runCatching { db.categories(sourceId, kind) }.getOrDefault(emptyList())
                    .filter { looksKids(it.name) && !HiddenContentStore.isCategoryHidden(context, sourceId, kind, it.id, it.name) }
                for (category in categories.take(8)) {
                    val items = runCatching { db.media(sourceId, kind, category.id, limit = 24) }.getOrDefault(emptyList())
                        .let { HiddenContentStore.visible(context, it) }.filter { suitable(context, it) }
                    if (items.isEmpty()) continue
                    buckets += items
                    if (kind != Kind.LIVE && items.size >= 4 && perCategory.size < 6) perCategory += Rail(category.name.trim(), items)
                }
            }
            // Round-robin so one big category doesn't fill the whole row.
            val mixed = ArrayList<MediaEntry>()
            var i = 0
            while (mixed.size < 30 && buckets.any { i < it.size }) { buckets.forEach { b -> if (i < b.size && mixed.size < 30) mixed += b[i] }; i++ }
            if (mixed.isNotEmpty()) rails += Rail(label, mixed.distinctBy { "${it.sourceId}:${it.uid}" })
        }
        return rails + perCategory.distinctBy { it.title.lowercase() }
    }

    /** With TMDB: drop titles it knows as horror, thriller, crime and the like. */
    private fun suitable(context: Context, item: MediaEntry): Boolean {
        if (item.kind == Kind.LIVE) return true
        val genres = runCatching { TmdbClient.cachedMatch(context, item)?.genres }.getOrNull().orEmpty()
        return genres.isBlank() || !notForKids.containsMatchIn(genres)
    }

    // ---- TMDB rows (cached 12 hours) ----
    private const val PREFS = "aurea_kids_home"
    private const val TTL_MS = 12 * 60 * 60 * 1000L

    fun tmdbAvailable(context: Context) = TmdbSettings.enabled(context) && TmdbSettings.apiKey(context).isNotBlank()

    fun isFresh(context: Context, sourceIds: List<Long>): Boolean {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return p.getString("for", "") == key(sourceIds) && System.currentTimeMillis() - p.getLong("at", 0L) <= TTL_MS
    }

    fun cachedTmdb(context: Context, db: CatalogDatabase, sourceIds: List<Long>): List<Rail> = runCatching {
        val allowed = sourceIds.toSet()
        val arr = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("rails", "[]"))
        (0 until arr.length()).mapNotNull { i ->
            val r = arr.getJSONObject(i); val items = r.getJSONArray("items")
            val entries = (0 until items.length()).mapNotNull { j ->
                val o = items.getJSONObject(j)
                val kind = runCatching { Kind.valueOf(o.getString("k")) }.getOrNull() ?: return@mapNotNull null
                if (o.getLong("s") !in allowed) null else db.mediaById(o.getLong("s"), kind, o.getString("u"))
            }
            Rail(r.getString("t"), HiddenContentStore.visible(context, entries)).takeIf { it.entries.size >= 3 }
        }
    }.getOrDefault(emptyList())

    /** Network + DB: call from Dispatchers.IO. */
    suspend fun buildTmdb(context: Context, db: CatalogDatabase, sourceIds: List<Long>): List<Rail> {
        if (!tmdbAvailable(context) || sourceIds.isEmpty()) return emptyList()
        val safeMovie = mapOf("include_adult" to "false", "certification_country" to "US", "certification.lte" to "PG", "sort_by" to "popularity.desc", "vote_count.gte" to "30")
        val specs = listOf(
            Triple("Family movies", Kind.MOVIE) { TmdbClient.list(context, "discover/movie", "movie", safeMovie + ("with_genres" to "10751"), pages = 4) },
            Triple("Animated movies", Kind.MOVIE) { TmdbClient.list(context, "discover/movie", "movie", safeMovie + ("with_genres" to "16"), pages = 4) },
            Triple("Shows for kids", Kind.SERIES) { TmdbClient.list(context, "discover/tv", "tv", mapOf("include_adult" to "false", "with_genres" to "10762", "sort_by" to "popularity.desc"), pages = 3) },
            Triple("Cartoon series", Kind.SERIES) { TmdbClient.list(context, "discover/tv", "tv", mapOf("include_adult" to "false", "with_genres" to "16,10751", "without_genres" to "80,18,10768", "sort_by" to "popularity.desc"), pages = 3) }
        )
        val sources = db.sources().filter { it.id in sourceIds }
        val budget = ProviderTitleLookup.Budget(60, label = "kids_home")
        val rails = ArrayList<Rail>()
        for ((title, kind, fetch) in specs) {
            val list = runCatching { fetch() }.getOrDefault(emptyList())
            val at = java.util.TreeMap<Int, MediaEntry>()
            ProviderTitleLookup.findEach(context, db, sources, list.map { Triple(kind, it.title, it.year) }, budget, 18) { i, hit -> at[i] = hit }
            Rail(title, HiddenContentStore.visible(context, at.values.toList())).takeIf { it.entries.size >= 3 }?.let { rails += it }
        }
        budget.report(context)
        val arr = JSONArray()
        rails.forEach { rail ->
            val items = JSONArray()
            rail.entries.forEach { e -> items.put(JSONObject().put("s", e.sourceId).put("k", e.kind.name).put("u", e.uid)) }
            arr.put(JSONObject().put("t", rail.title).put("items", items))
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("for", key(sourceIds)).putLong("at", System.currentTimeMillis()).putString("rails", arr.toString()).apply()
        return rails
    }

    private fun key(ids: List<Long>) = ids.sorted().joinToString(",")
}

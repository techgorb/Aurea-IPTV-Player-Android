package com.techgorb.iptv.nativeapp.data

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import android.content.Context
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * "Does my provider have this title?" for every source type.
 *  - Xtream / M3U: the whole catalogue is on the phone, so it's a local check.
 *  - Stalker: the catalogue isn't stored (too big), so the portal's own search is
 *    asked for that one title. Results are saved, so each title is searched once.
 *    Searches are spaced out, run only on Wi-Fi and never while something plays.
 *    Titles the portal doesn't have are remembered for 3 days.
 */
object ProviderTitleLookup {
    /**
     * Limits how many portal searches one job (a set of rows, a smart search) may use.
     * [interactive] = you opened this screen yourself (actor page, More like this,
     * smart search): searches run on any network. Background jobs (Home rows,
     * recommendations) wait for Wi-Fi and never run during playback.
     */
    class Budget(var remaining: Int, val interactive: Boolean = false, val label: String = "") {
        var localHits = 0; var portalSearches = 0; var portalHits = 0; var skipped = ""
        /** One summary line in the App log (no titles). */
        fun report(context: Context) {
            if (label.isBlank()) return
            AppLog.record(context, "TMDB", "LIBRARY_MATCH", "job=$label local=$localHits portalSearches=$portalSearches portalFound=$portalHits" +
                (if (skipped.isNotBlank()) " portalSkipped=$skipped" else ""))
        }
    }

    private const val MISS_PREFS = "aurea_portal_title_misses"
    private const val MISS_TTL_MS = 3L * 24 * 60 * 60 * 1000
    private val portalLock = Mutex()

    /**
     * Progressive lookup for a list of titles: every local match is reported first
     * (instant), then Stalker portal searches run only for the rest and each hit is
     * reported the moment it's found. onHit gets the title's index in [wanted].
     */
    suspend fun findEach(context: Context, db: TvDatabase, sources: List<Source>,
                         wanted: List<Triple<Kind, String, String>>, budget: Budget, maxHits: Int,
                         person: String = "",
                         onHit: suspend (index: Int, entry: MediaEntry) -> Unit) {
        val seen = HashSet<String>()
        val missing = ArrayList<Int>()
        var hits = 0
        for ((i, w) in wanted.withIndex()) {
            if (hits >= maxHits) return
            currentCoroutineContext().ensureActive()
            val hit = find(context, db, sources, w.first, w.second, w.third, budget, portal = false, person = person)
            if (hit == null) { missing += i; continue }
            if (seen.add("${hit.sourceId}:${hit.uid}")) { hits++; onHit(i, hit) }
        }
        for (i in missing) {
            if (hits >= maxHits || budget.remaining <= 0) return
            currentCoroutineContext().ensureActive()
            val w = wanted[i]
            val hit = find(context, db, sources, w.first, w.second, w.third, budget, local = false, person = person) ?: continue
            if (seen.add("${hit.sourceId}:${hit.uid}")) { hits++; onHit(i, hit) }
        }
    }

    suspend fun find(context: Context, db: TvDatabase, sources: List<Source>, kind: Kind,
                     title: String, year: String, budget: Budget, portal: Boolean = true, local: Boolean = true,
                     person: String = ""): MediaEntry? {
        val ids = sources.map { it.id }
        // Never suggest a title the user hid, or one in a parental-locked category or
        // blocked for a Kids profile: TMDB rows, recommendations, actor pages and smart
        // search all come through here.
        val hiddenOk = com.techgorb.iptv.nativeapp.ui.HiddenContentStore.visibleFilter(context)
        val allowed: (MediaEntry) -> Boolean = { hiddenOk(it) && com.techgorb.iptv.nativeapp.ui.ParentalControls.visibleMedia(context, it) }
        if (local) LibraryMatch.find(db, ids, kind, title, year, person, allowed)?.let { budget.localHits++; return it }
        if (!portal) return null
        val stalker = sources.filter { it.type == SourceType.STALKER }
        if (stalker.isEmpty()) return null
        // Automatic, no setting: searches the user starts always run; background ones
        // (TMDB home rows, recommendations) pause during playback and in Low data mode.
        if (!budget.interactive && FeaturePreferences.lowDataActive(context)) { budget.skipped = "low_data"; return null }
        blockedReason(context, budget.interactive)?.let { budget.skipped = it; return null }
        val query = searchTerm(title)
        if (query.length < 2) return null
        val repository = CatalogRepository(db)
        for (source in stalker) {
            if (budget.remaining <= 0) return null
            val missKey = "${source.id}|${kind.name}|${query.lowercase()}"
            if (recentlyMissed(context, missKey)) continue
            // Exact spelling first; then a simpler spelling for transliterated titles
            // ("Chaahat" → "Chahat", "Deewana" → "Diwana"), since portal search is literal.
            for (term in listOf(query, simplerSpelling(query)).distinct()) {
                if (budget.remaining <= 0) break
                budget.remaining--
                budget.portalSearches++
                portalLock.withLock {
                    runCatching { repository.searchStalkerVodGlobal(source, term, maxPages = 1, quiet = true) }
                    delay(if (budget.interactive) 120L else 350L) // gentle on the portal
                }
                val hit = LibraryMatch.find(db, listOf(source.id), kind, title, year, person, allowed)
                if (hit != null) { budget.portalHits++; return hit }
            }
            rememberMiss(context, missKey)
        }
        return null
    }

    /**
     * Why background portal searches must wait right now, or null if they may run.
     * Only real playback counts: a paused player kept for the mini-player doesn't.
     */
    private fun blockedReason(context: Context, interactive: Boolean): String? {
        if (interactive) return null
        // Mobile data is fine; users who want to save data turn on Low data mode.
        val playing = runCatching { com.techgorb.iptv.nativeapp.ui.PlayerBackgroundRuntime.isActivelyPlaying() }.getOrDefault(false)
        return if (playing) "playing" else null
    }

    private fun searchTerm(title: String): String = LibraryMatch.queryTerm(title)

    private fun simplerSpelling(term: String): String = term.lowercase()
        .replace("aa", "a").replace("ee", "i").replace("oo", "u").replace(Regex("([bcdfgjklmnpqrstvwxz])\\1"), "$1")

    private fun recentlyMissed(context: Context, key: String): Boolean {
        val at = context.getSharedPreferences(MISS_PREFS, Context.MODE_PRIVATE).getLong(key, 0L)
        return at > 0L && System.currentTimeMillis() - at < MISS_TTL_MS
    }

    private fun rememberMiss(context: Context, key: String) {
        val prefs = context.getSharedPreferences(MISS_PREFS, Context.MODE_PRIVATE)
        val edit = prefs.edit().putLong(key, System.currentTimeMillis())
        if (prefs.all.size > 3000) prefs.all.entries.sortedBy { it.value as? Long ?: 0L }.take(1000).forEach { edit.remove(it.key) }
        edit.apply()
    }

    fun clearMisses(context: Context) { context.getSharedPreferences(MISS_PREFS, Context.MODE_PRIVATE).edit().clear().apply() }
}

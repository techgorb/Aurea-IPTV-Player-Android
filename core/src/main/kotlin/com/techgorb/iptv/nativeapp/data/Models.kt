package com.techgorb.iptv.nativeapp.data

enum class SourceType { M3U, XTREAM, STALKER }
enum class Kind { LIVE, MOVIE, SERIES }
/** Added-date sorting uses provider timestamps when supplied; undated sources fall back to stable first-seen row order. */
enum class VodSort(val label:String) {
    NAME_ASC("A to Z"), NAME_DESC("Z to A"),
    RECENTLY_LOADED("Recently added"), EARLIER_LOADED("Oldest added"),
    RATING("Top rated"), RELEASE_YEAR("Newest release")
}
data class Source(
    val id: Long = 0, val name: String, val type: SourceType,
    val server: String, val username: String = "", val password: String = "",
    val mac: String = "", val m3uMode: String = "auto",
    val credentialRecoveryNeeded:Boolean = false,
    /** Follow provider HTTP and HTML/JavaScript content redirects when indexing this source. */
    val followRedirects:Boolean = true,
    /** Explicit per-source approval for unencrypted HTTP connections. */
    val allowInsecureHttp:Boolean = true
)
data class Category(val id: String, val name: String, val kind: Kind,
    /** Browsing-only provider scope. -1 means "All selected sources". */
    val sourceId:Long = -1L)
data class MediaEntry(
    val sourceId: Long, val id: String, val kind: Kind,
    val categoryId: String, val categoryName: String,
    val name: String, val url: String = "", val artwork: String = "",
    val extension: String = "", val parentId: String = "", val subtitle: String = "",
    val stalkerMeta: String = "", val epgId: String = "",
    /** Stable local identity; raw id is retained unchanged for stream resolution. */
    val uid: String = id,
    /** Route-aware category memberships. One title may appear in several genres. */
    val extraCategoryIds: List<String> = emptyList(),
    /** Provider-supplied Unix timestamp; zero means the source supplied no date. */
    val providerAddedAt: Long = 0L
)

/** Lightweight season reference: episode data stays on the portal until a title is opened. */
data class StalkerSeason(val id:String, val title:String, val number:Int, val cmd:String = "")


/** Provider page completion policy shared by category discovery and deep paging.
 * Use provider totals when available; otherwise infer continuation from the
 * returned page size. An empty page is retryable only when the known total proves
 * that provider rows should still exist in that page's range.
 */
object CatalogPagePolicy {
    fun hasMore(page:Int, providerTotal:Int, pageSize:Int, returned:Int):Boolean {
        if(page<=0)return false
        // A known positive total can prove that an empty page arrived too early.
        // Keep that route retryable; never mark an incomplete provider response complete.
        if(providerTotal>0 && pageSize>0) {
            val rowsBefore=(page.toLong()-1L)*pageSize.toLong()
            val rowsObserved=returned.coerceAtMost(pageSize).coerceAtLeast(0).toLong()
            return rowsBefore+rowsObserved < providerTotal.toLong()
        }
        if(returned<=0)return false
        return pageSize<=0 || returned>=pageSize
    }
}


/** Avoid calling a dedicated module total exact when the portal aliases it to
 * the same mixed VOD header and exposes no separate category directory. */
object ProviderTotalsPolicy {
    fun isIndependentDedicatedTotal(hasOwnCategoryRoutes:Boolean, mixedVodTotal:Long?, dedicatedTotal:Long?):Boolean {
        if(dedicatedTotal==null)return false
        return hasOwnCategoryRoutes || mixedVodTotal==null || dedicatedTotal!=mixedVodTotal
    }
}


/** First-page kind classification used only for category-total estimates. A tie
 * remains unknown; callers must never convert the mixed total into an exact split. */
object CatalogCountPolicy {
    fun dominantSampleKind(movieSamples:Int, seriesSamples:Int):Kind? = when {
        movieSamples>seriesSamples -> Kind.MOVIE
        seriesSamples>movieSamples -> Kind.SERIES
        else -> null
    }
}

/** Normalizes provider added dates without inventing dates when none are supplied. */
object ProviderAddedDate {
    fun parse(raw: String?): Long {
        val value = raw?.trim().orEmpty()
        if (value.isBlank() || value.equals("null", true) || value == "0") return 0L
        value.toLongOrNull()?.let { return if (it > 10_000_000_000L) it / 1000L else it }
        val patterns = listOf(
            java.time.format.DateTimeFormatter.ISO_INSTANT,
            java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME,
            java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        )
        for (pattern in patterns) {
            try {
                return when (pattern) {
                    java.time.format.DateTimeFormatter.ISO_INSTANT -> java.time.Instant.from(pattern.parse(value)).epochSecond
                    java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME -> java.time.OffsetDateTime.parse(value, pattern).toEpochSecond()
                    else -> java.time.LocalDateTime.parse(value, pattern).toEpochSecond(java.time.ZoneOffset.UTC)
                }
            } catch (_: Exception) { }
        }
        return 0L
    }
}

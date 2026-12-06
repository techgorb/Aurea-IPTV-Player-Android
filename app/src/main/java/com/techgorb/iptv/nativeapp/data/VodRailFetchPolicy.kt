package com.techgorb.iptv.nativeapp.data

/** Controls on-demand VOD-category sampling without crawling a provider's full library.
 * A Stalker page may contain only the opposite content kind (a mixed VOD module).
 * Looking at just that first page used to leave the entire All section blank.
 */
object VodRailFetchPolicy {
    const val PAGE_SIZE = 80
    const val MAX_EMPTY_KIND_PROBES = 3
    // Give the selected row more chances to reach series within mixed VOD
    // pages. Adjacent rows use fewer requests so they never monopolize I/O.
    const val MAX_FOREGROUND_EMPTY_KIND_PROBES = 8
    const val MAX_BACKGROUND_EMPTY_KIND_PROBES = 2
    // Keep only a few recently viewed category snapshots; a single active
    // category may page continuously without a silent fixed title limit.
    const val MAX_CACHED_CATEGORIES = 6

    fun hasBrowsableCategories(categoryIds:Iterable<String>):Boolean =
        categoryIds.any {it.isNotBlank() && it!="*" && it!="0"}

    fun shouldContinueEmptyProbe(
        attempts: Int,
        alreadyVisible: Int,
        providerHasMore: Boolean,
        failed: Boolean = false,
        maxProbes:Int = MAX_EMPTY_KIND_PROBES
    ): Boolean = !failed && alreadyVisible == 0 && providerHasMore &&
        attempts < maxProbes

}

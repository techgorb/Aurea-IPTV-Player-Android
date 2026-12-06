package com.techgorb.iptv.nativeapp.data

/** Foreground-first VOD paging decisions, independent of Activity/RecyclerView.
 * Only the currently focused category may use the reserved foreground slot.
 * This is lazy browsing, not a full library scan.
 */
object VodRailPriorityPolicy {
    const val FOREGROUND_SLOTS = 2
    const val BACKGROUND_SLOTS = 2
    // Portal pages hold ~14 titles; start the next fetch two pages early so Right-scrolling never waits.
    const val PREFETCH_EDGE = 24

    fun shouldPromote(waitingInBackground: Boolean, activeJob: Boolean, focused: Boolean): Boolean =
        waitingInBackground && activeJob && focused

    fun shouldResumeAfterPromotion(
        wasCancelled: Boolean,
        promotionRequested: Boolean,
        sameCategory: Boolean,
        attached: Boolean,
        stillFocused: Boolean
    ): Boolean = wasCancelled && promotionRequested && sameCategory && attached && stillFocused

    // Eviction must not send an already visible rail back to the first title.
    fun nextOffset(cachedItems: Int, visibleItems: Int): Int =
        maxOf(cachedItems, visibleItems).coerceAtLeast(0)

    /** A failed rail heals itself: wait 2.5 s, 5 s, 7.5 s... (max 10 s) then try again,
     * up to MAX_AUTO_RETRIES times; after that only an explicit OK retries. */
    const val MAX_AUTO_RETRIES = 4
    fun retryDelayMs(failures: Int): Long = (2_500L * failures.coerceAtLeast(1)).coerceAtMost(10_000L)
    fun mayAutoRetry(failures: Int, sinceFailureMs: Long): Boolean =
        failures in 1..MAX_AUTO_RETRIES && sinceFailureMs >= retryDelayMs(failures)

    /** First paint of an untouched rail returns after one provider page; later pages fill in behind it. */
    const val FIRST_PAINT_TARGET = 12
    fun pageTarget(offset: Int, limit: Int): Int = if (offset == 0) minOf(FIRST_PAINT_TARGET, limit) else limit

    fun needsNextPage(position: Int, total: Int): Boolean =
        total > 0 && position >= total - PREFETCH_EDGE
}

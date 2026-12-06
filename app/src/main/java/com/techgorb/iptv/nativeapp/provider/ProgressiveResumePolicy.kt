package com.techgorb.iptv.nativeapp.provider

/** Pure policy for safe single-file HTTP range resume. */
object ProgressiveResumePolicy {
    const val DEFAULT_OVERLAP_BYTES = 64 * 1024L

    data class Plan(
        val previousBytes: Long,
        val rangeStart: Long,
        val overlapBytes: Int,
        val usesValidator: Boolean
    ) {
        val appendOffset: Long get() = previousBytes
    }

    /**
     * A stable validator allows a normal Range/If-Range request. Without one, request
     * a small tail overlap so the response can prove it continues the saved entity.
     */
    fun createPlan(
        previousBytes: Long,
        hasStableValidator: Boolean,
        forceFullResponse: Boolean
    ): Plan? {
        if (previousBytes <= 0L || forceFullResponse) return null
        val overlap = if (hasStableValidator) 0 else minOf(DEFAULT_OVERLAP_BYTES, previousBytes).toInt()
        return Plan(
            previousBytes = previousBytes,
            rangeStart = previousBytes - overlap,
            overlapBytes = overlap,
            usesValidator = hasStableValidator
        )
    }

    fun isExpectedRangeStart(plan: Plan, responseRangeStart: Long?): Boolean =
        responseRangeStart != null && responseRangeStart == plan.rangeStart

    fun isUsableRangeTotal(plan: Plan, responseRangeTotal: Long?): Boolean =
        responseRangeTotal != null && responseRangeTotal > plan.previousBytes

    /** A 206 must cover the append point and describe the same byte count it sends. */
    fun isUsableRangeWindow(
        plan: Plan,
        responseRangeStart: Long?,
        responseRangeEnd: Long?,
        responseRangeTotal: Long?,
        responseBodyLength: Long
    ): Boolean {
        val start = responseRangeStart ?: return false
        val end = responseRangeEnd ?: return false
        val total = responseRangeTotal ?: return false
        if (start != plan.rangeStart || end < plan.previousBytes || end >= total) return false
        val declaredRangeBytes = end - start + 1L
        return responseBodyLength < 0L || responseBodyLength == declaredRangeBytes
    }

    fun overlapMatches(savedTail: ByteArray, responsePrefix: ByteArray): Boolean =
        savedTail.isNotEmpty() && savedTail.size == responsePrefix.size && savedTail.contentEquals(responsePrefix)
}

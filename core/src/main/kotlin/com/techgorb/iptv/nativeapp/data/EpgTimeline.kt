package com.techgorb.iptv.nativeapp.data

/** Pure timeline shaping for the phone guide. Unknown intervals are explicit, never fabricated shows. */
data class EpgTimelineSegment(
    val startMs: Long,
    val endMs: Long,
    val title: String,
    val description: String = "",
    val hasProgramme: Boolean
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}

object EpgTimeline {
    const val HOUR_MS = 3_600_000L

    fun windowStart(nowMs: Long): Long = Math.floorDiv(nowMs, HOUR_MS) * HOUR_MS

    /** Produces a contiguous, clipped six-hour timeline. Gaps are labelled "No information". */
    fun segments(
        programmes: List<EpgProgram>,
        startMs: Long,
        hours: Int = 6
    ): List<EpgTimelineSegment> {
        require(hours in 1..24) { "Timeline hours must be between 1 and 24" }
        val endMs = startMs + hours * HOUR_MS
        val ordered = programmes.asSequence()
            .filter { it.endMs > it.startMs && it.endMs > startMs && it.startMs < endMs }
            .sortedWith(compareBy<EpgProgram> { it.startMs }.thenBy { it.endMs })
            .toList()
        val result = ArrayList<EpgTimelineSegment>(ordered.size + 2)
        var cursor = startMs
        for (programme in ordered) {
            val clippedStart = maxOf(programme.startMs, startMs, cursor)
            val clippedEnd = minOf(programme.endMs, endMs)
            if (clippedStart >= clippedEnd) continue
            if (clippedStart > cursor) {
                result += EpgTimelineSegment(cursor, clippedStart, "No information", hasProgramme = false)
            }
            result += EpgTimelineSegment(
                clippedStart, clippedEnd, programme.title.ifBlank { "No information" },
                programme.description, programme.title.isNotBlank()
            )
            cursor = clippedEnd
            if (cursor >= endMs) break
        }
        if (cursor < endMs) result += EpgTimelineSegment(cursor, endMs, "No information", hasProgramme = false)
        return result
    }

    fun current(programmes: List<EpgProgram>, nowMs: Long): EpgProgram? = programmes
        .filter { it.startMs <= nowMs && it.endMs > nowMs }
        .maxByOrNull { it.startMs }

    fun next(programmes: List<EpgProgram>, nowMs: Long): EpgProgram? = programmes
        .filter { it.startMs > nowMs && it.endMs > it.startMs }
        .minByOrNull { it.startMs }
}

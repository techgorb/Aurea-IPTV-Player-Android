package com.techgorb.iptv.nativeapp.data

object EpgTimelineTest {
    @JvmStatic fun main(args: Array<String>) {
        val hour = EpgTimeline.HOUR_MS
        val start = 1_800_000_000_000L / hour * hour
        val programmes = listOf(
            EpgProgram("c", start - hour, start + hour, "Before + current"),
            EpgProgram("c", start + hour, start + 2 * hour, "Second"),
            EpgProgram("c", start + 4 * hour, start + 7 * hour, "Beyond window")
        )
        val segments = EpgTimeline.segments(programmes, start, 6)
        check(segments.first().title == "Before + current")
        check(segments.first().startMs == start)
        check(segments.first().endMs == start + hour)
        check(segments.any { !it.hasProgramme && it.title == "No information" && it.startMs == start + 2 * hour && it.endMs == start + 4 * hour })
        check(segments.last().endMs == start + 6 * hour)
        check(segments.sumOf { it.durationMs } == 6 * hour)
        check(segments.zipWithNext().all { (a, b) -> a.endMs == b.startMs })
        check(EpgTimeline.current(programmes, start + 30 * 60_000L)?.title == "Before + current")
        check(EpgTimeline.next(programmes, start + 30 * 60_000L)?.title == "Second")
        check(EpgTimeline.segments(emptyList(), start, 6).single().let { !it.hasProgramme && it.durationMs == 6 * hour })
        check(EpgTimeline.segments(listOf(EpgProgram("c", start, start, "Invalid")), start).single().title == "No information")
        println("EpgTimelineTest: PASS")
    }
}

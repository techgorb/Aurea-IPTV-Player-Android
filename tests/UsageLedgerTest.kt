import com.techgorb.iptv.nativeapp.usage.*
import java.time.Instant
import java.time.ZoneId

private class MemoryUsageStore : UsageKeyValueStore {
    private val values = mutableMapOf<String, Any>()
    override fun getLong(key: String, defaultValue: Long): Long = values[key] as? Long ?: defaultValue
    override fun putLong(key: String, value: Long) { values[key] = value }
    override fun getString(key: String, defaultValue: String): String = values[key] as? String ?: defaultValue
    override fun putString(key: String, value: String) { values[key] = value }
}

fun main() {
    val zone = ZoneId.of("America/Toronto")
    val store = MemoryUsageStore()
    val ledger = UsageLedger(store, zone)
    val sourceA = 11L
    val sourceB = 12L
    val saturday = Instant.parse("2026-11-14T16:00:00Z").toEpochMilli()

    UsagePeriod.values().forEach { ledger.setLimit(sourceA, UsageActivity.LIVE_TV, it, 1_000L) }
    ledger.setThresholds(sourceA, UsageActivity.LIVE_TV, listOf(50, 80, 100, 80))
    check(ledger.thresholds(sourceA, UsageActivity.LIVE_TV) == listOf(50, 80, 100))
    check(ledger.recordBytes(sourceA, UsageActivity.LIVE_TV, 400L, saturday).isEmpty())
    val half = ledger.recordBytes(sourceA, UsageActivity.LIVE_TV, 150L, saturday)
    check(half.size == 3 && half.all { it.percent == 50 }) { "Expected 50% warning for all periods: $half" }
    check(ledger.recordBytes(sourceA, UsageActivity.LIVE_TV, 10L, saturday).isEmpty()) { "Warnings should not repeat" }
    val upper = ledger.recordBytes(sourceA, UsageActivity.LIVE_TV, 440L, saturday)
    check(upper.size == 6 && upper.map { it.percent }.toSet() == setOf(80, 100))
    check(ledger.isLimitReached(sourceA, UsageActivity.LIVE_TV, UsagePeriod.DAILY, saturday))
    check(ledger.backgroundOperationsPaused(sourceA, saturday))

    val sunday = Instant.parse("2026-11-15T16:00:00Z").toEpochMilli()
    check(ledger.usedBytes(sourceA, UsageActivity.LIVE_TV, UsagePeriod.DAILY, sunday) == 0L)
    check(ledger.usedBytes(sourceA, UsageActivity.LIVE_TV, UsagePeriod.WEEKLY, sunday) == 1_000L)
    val monday = Instant.parse("2026-11-16T16:00:00Z").toEpochMilli()
    check(ledger.usedBytes(sourceA, UsageActivity.LIVE_TV, UsagePeriod.WEEKLY, monday) == 0L)

    val nextMonth = Instant.parse("2026-12-01T05:00:00Z").toEpochMilli() // Toronto local midnight
    check(ledger.usedBytes(sourceA, UsageActivity.LIVE_TV, UsagePeriod.MONTHLY, nextMonth) == 0L)
    check(ledger.usedBytes(sourceB, UsageActivity.LIVE_TV, UsagePeriod.DAILY, saturday) == 0L)
    check(ledger.usedBytes(sourceA, UsageActivity.MOVIES, UsagePeriod.DAILY, saturday) == 0L)
    check(!ledger.backgroundOperationsPaused(sourceB, saturday))
    check(ledger.limitBytes(sourceB, UsageActivity.LIVE_TV, UsagePeriod.DAILY) == 0L)

    // Byte addition saturates rather than wrapping negative at Long.MAX_VALUE.
    ledger.recordBytes(sourceB, UsageActivity.SERIES, Long.MAX_VALUE, saturday)
    ledger.recordBytes(sourceB, UsageActivity.SERIES, 99L, saturday)
    check(ledger.usedBytes(sourceB, UsageActivity.SERIES, UsagePeriod.DAILY, saturday) == Long.MAX_VALUE)

    println("PASS: daily, ISO-weekly and monthly rollovers; Toronto local calendar; source/activity isolation; custom thresholds; duplicate alert suppression; budget stop state; overflow-safe byte accounting")
}

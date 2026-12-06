package com.techgorb.iptv.nativeapp.usage

import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.WeekFields

enum class UsagePeriod(val label: String) {
    DAILY("Daily"), WEEKLY("Weekly"), MONTHLY("Monthly");

    fun key(atMillis: Long, zone: ZoneId): String {
        val date = Instant.ofEpochMilli(atMillis).atZone(zone).toLocalDate()
        return when (this) {
            DAILY -> date.toString()
            WEEKLY -> {
                val fields = WeekFields.ISO
                "%04d-W%02d".format(date.get(fields.weekBasedYear()), date.get(fields.weekOfWeekBasedYear()))
            }
            MONTHLY -> YearMonth.from(date).toString()
        }
    }
}

enum class UsageActivity(val label: String) {
    LIVE_TV("Live TV"), MOVIES("Movies"), SERIES("Series");

    companion object {
        fun forKind(kindName: String): UsageActivity = when (kindName.uppercase()) {
            "LIVE" -> LIVE_TV
            "SERIES" -> SERIES
            else -> MOVIES
        }
    }
}

interface UsageKeyValueStore {
    fun getLong(key: String, defaultValue: Long = 0L): Long
    fun putLong(key: String, value: Long)
    fun getString(key: String, defaultValue: String = ""): String
    fun putString(key: String, value: String)
}

data class UsageWarning(
    val sourceId: Long,
    val activity: UsageActivity,
    val period: UsagePeriod,
    val percent: Int,
    val usedBytes: Long,
    val limitBytes: Long
) {
    val message: String
        get() = "${activity.label} has reached $percent% of its ${period.label.lowercase()} data limit. Active playback will continue."
}

/** Playback usage ledger, keyed by source/activity and local calendar periods. */
class UsageLedger(
    private val store: UsageKeyValueStore,
    private val zone: ZoneId = ZoneId.systemDefault()
) {
    companion object {
        val DEFAULT_THRESHOLDS = listOf(80, 90, 100)
        private const val PREFIX = "iptv.usage.v1"
    }

    fun setLimit(sourceId: Long, activity: UsageActivity, period: UsagePeriod, bytes: Long) {
        require(sourceId > 0L) { "A saved source is required" }
        require(bytes >= 0L) { "Limit cannot be negative" }
        store.putLong(limitKey(sourceId, activity, period), bytes)
    }

    /** Zero means no limit for that source/activity/period. */
    fun limitBytes(sourceId: Long, activity: UsageActivity, period: UsagePeriod): Long =
        store.getLong(limitKey(sourceId, activity, period), 0L).coerceAtLeast(0L)

    fun usedBytes(sourceId: Long, activity: UsageActivity, period: UsagePeriod, atMillis: Long = System.currentTimeMillis()): Long =
        store.getLong(usageKey(sourceId, activity, period, period.key(atMillis, zone)), 0L).coerceAtLeast(0L)

    fun isLimitReached(sourceId: Long, activity: UsageActivity, period: UsagePeriod, atMillis: Long = System.currentTimeMillis()): Boolean {
        val limit = limitBytes(sourceId, activity, period)
        return limit > 0L && usedBytes(sourceId, activity, period, atMillis) >= limit
    }

    /** Pause optional source refresh work after any configured playback budget for this source is exhausted. */
    fun backgroundOperationsPaused(sourceId: Long, atMillis: Long = System.currentTimeMillis()): Boolean =
        UsageActivity.values().any { activity ->
            UsagePeriod.values().any { period -> isLimitReached(sourceId, activity, period, atMillis) }
        }

    fun setThresholds(sourceId: Long, activity: UsageActivity, percentages: List<Int>) {
        require(sourceId > 0L) { "A saved source is required" }
        require(percentages.all { it in 1..100 }) { "Alert percentages must be between 1 and 100" }
        store.putString(thresholdKey(sourceId, activity), percentages.distinct().sorted().joinToString(","))
    }

    fun thresholds(sourceId: Long, activity: UsageActivity): List<Int> {
        val raw = store.getString(thresholdKey(sourceId, activity), "__default__")
        if (raw == "__default__") return DEFAULT_THRESHOLDS
        return raw.split(',').mapNotNull { it.trim().toIntOrNull() }.filter { it in 1..100 }.distinct().sorted()
    }

    /** Add actual completed Media3 load bytes to all three active accounting windows. */
    fun recordBytes(
        sourceId: Long,
        activity: UsageActivity,
        bytes: Long,
        atMillis: Long = System.currentTimeMillis()
    ): List<UsageWarning> {
        require(sourceId > 0L) { "A saved source is required" }
        if (bytes <= 0L) return emptyList()
        val warnings = ArrayList<UsageWarning>(3)
        for (period in UsagePeriod.values()) {
            val periodId = period.key(atMillis, zone)
            val usageKey = usageKey(sourceId, activity, period, periodId)
            val previous = store.getLong(usageKey, 0L).coerceAtLeast(0L)
            val updated = safeAdd(previous, bytes)
            store.putLong(usageKey, updated)
            val limit = limitBytes(sourceId, activity, period)
            if (limit <= 0L) continue
            val warnedKey = warnedKey(sourceId, activity, period, periodId)
            val warned = store.getString(warnedKey, "").split(',').mapNotNull { it.toIntOrNull() }.toMutableSet()
            val beforePercent = percent(previous, limit)
            val afterPercent = percent(updated, limit)
            val newlyCrossed = thresholds(sourceId, activity).filter { it !in warned && beforePercent < it && afterPercent >= it }
            newlyCrossed.forEach { threshold ->
                warnings += UsageWarning(sourceId, activity, period, threshold, updated, limit)
                warned += threshold
            }
            if (newlyCrossed.isNotEmpty()) store.putString(warnedKey, warned.sorted().joinToString(","))
        }
        return warnings
    }

    private fun percent(value: Long, limit: Long): Int {
        if (limit <= 0L) return 0
        if (value >= limit) return 100
        return ((value.toDouble() / limit.toDouble()) * 100.0).toInt().coerceIn(0, 100)
    }

    private fun safeAdd(left: Long, right: Long): Long = if (Long.MAX_VALUE - left < right) Long.MAX_VALUE else left + right
    private fun limitKey(sourceId: Long, activity: UsageActivity, period: UsagePeriod) = "$PREFIX.limit.$sourceId.${activity.name}.${period.name}"
    private fun thresholdKey(sourceId: Long, activity: UsageActivity) = "$PREFIX.alerts.$sourceId.${activity.name}"
    private fun usageKey(sourceId: Long, activity: UsageActivity, period: UsagePeriod, periodId: String) = "$PREFIX.used.$sourceId.${activity.name}.${period.name}.$periodId"
    private fun warnedKey(sourceId: Long, activity: UsageActivity, period: UsagePeriod, periodId: String) = "$PREFIX.warned.$sourceId.${activity.name}.${period.name}.$periodId"
}

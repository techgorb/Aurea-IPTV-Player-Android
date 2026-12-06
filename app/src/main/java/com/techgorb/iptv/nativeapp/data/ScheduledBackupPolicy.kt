package com.techgorb.iptv.nativeapp.data

/** Pure policy for predictable periodic backup cadence and bounded retention. */
object ScheduledBackupPolicy {
    fun intervalDays(frequency: String): Long = when (frequency.lowercase()) {
        "daily" -> 1L
        "weekly" -> 7L
        "monthly" -> 30L // WorkManager periodic intervals are durations, not calendar alarms.
        else -> throw IllegalArgumentException("Unsupported backup frequency.")
    }

    fun retentionCount(value: Int): Int = value.coerceIn(1, 20)

    fun isScheduledBackupName(name: String): Boolean =
        name.startsWith("iptv-player-scheduled-") && name.endsWith(".iptvbackup")

    /** Returns only managed backups that should be deleted; unrelated user files are untouched. */
    fun filesToDelete(names: List<String>, keep: Int): List<String> =
        names.filter(::isScheduledBackupName).sortedDescending().drop(retentionCount(keep))
}

package com.techgorb.iptv.nativeapp.data

fun main() {
    check(ScheduledBackupPolicy.intervalDays("daily") == 1L)
    check(ScheduledBackupPolicy.intervalDays("weekly") == 7L)
    check(ScheduledBackupPolicy.intervalDays("monthly") == 30L)
    check(runCatching { ScheduledBackupPolicy.intervalDays("hourly") }.isFailure)
    check(ScheduledBackupPolicy.retentionCount(0) == 1)
    check(ScheduledBackupPolicy.retentionCount(5) == 5)
    check(ScheduledBackupPolicy.retentionCount(500) == 20)
    val names = listOf(
        "notes.txt",
        "iptv-player-scheduled-20261101-100000.iptvbackup",
        "iptv-player-scheduled-20261102-100000.iptvbackup",
        "iptv-player-scheduled-20261103-100000.iptvbackup",
        "manual-portable-20261104.iptvbackup"
    )
    check(ScheduledBackupPolicy.filesToDelete(names, 2) == listOf("iptv-player-scheduled-20261101-100000.iptvbackup"))
    check(ScheduledBackupPolicy.filesToDelete(names, 20).isEmpty())
    println("PASS: scheduled backup daily/weekly/30-day monthly cadence, bounded retention, and managed-file-only cleanup")
}

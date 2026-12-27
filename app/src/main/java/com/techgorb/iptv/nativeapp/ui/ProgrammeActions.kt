package com.techgorb.iptv.nativeapp.ui

import android.content.Intent
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.techgorb.iptv.nativeapp.data.*
import com.techgorb.iptv.nativeapp.provider.M3uCatchup
import com.techgorb.iptv.nativeapp.provider.XtreamProvider
import java.text.DateFormat
import java.util.Date

/**
 * A channel's programmes with what can be done with each: watch live, watch a past one from
 * the provider's catch-up archive (Xtream, M3U playlists that declare it), start over, record,
 * or set a reminder. Shared by the Live TV screen and the full-screen channel list.
 */
object ProgrammeActions {
    data class Row(val title: String, val description: String, val startMs: Long, val endMs: Long,
                   val startLocal: String, val archive: Boolean)

    /**
     * Past (last [pastHours] hours, or the provider's archive), now and upcoming programmes,
     * oldest first. Network for Xtream archives: call from Dispatchers.IO.
     */
    suspend fun rows(db: CatalogDatabase, src: Source, channel: MediaEntry, pastHours: Int = 12): List<Row> {
        val now = System.currentTimeMillis()
        val from = now - pastHours * 3_600_000L
        if (src.type == SourceType.XTREAM) {
            val archive = runCatching { XtreamProvider(src).catchupPrograms(channel.id) }.getOrDefault(emptyList())
                .map { Row(it.title, it.description, it.startMs, it.endMs, it.startLocal, it.hasArchive) }
            if (archive.isNotEmpty()) return archive.filter { it.endMs > from || it.archive }.sortedBy { it.startMs }
        }
        val m3uCatchup = src.type == SourceType.M3U && M3uCatchup.info(channel) != null
        val programmes = runCatching {
            if (src.type == SourceType.STALKER) EpgRepository(db).schedule(src, channel)
            else listOf(channel.epgId, channel.id).filter { it.isNotBlank() }.firstNotNullOfOrNull { id ->
                db.epgRange(src.id, id, if (m3uCatchup) now - 7L * 86_400_000L else from).takeIf { it.isNotEmpty() }
            }.orEmpty()
        }.getOrDefault(emptyList())
        return programmes.sortedBy { it.startMs }.distinctBy { it.startMs }.map {
            Row(it.title, it.description, it.startMs, it.endMs, "",
                m3uCatchup && it.endMs <= now && M3uCatchup.available(channel, it.startMs, now))
        }.filter { it.endMs > from || it.archive }
    }

    fun canWatchPast(src: Source, row: Row): Boolean =
        row.archive && (src.type == SourceType.M3U || (src.type == SourceType.XTREAM && row.startLocal.isNotBlank()))

    /** Hold OK on a programme: everything that can be done with it. */
    fun showMenu(activity: AppCompatActivity, src: Source, channel: MediaEntry, row: Row,
                 watchLive: () -> Unit, beforePlayback: () -> Unit = {}) {
        val clock = DateFormat.getTimeInstance(DateFormat.SHORT)
        val now = System.currentTimeMillis()
        val options = ArrayList<Pair<String, () -> Unit>>()
        val past = canWatchPast(src, row)
        when {
            row.endMs <= now -> if (past) options += "▶\uFE0E  Watch (catch-up)" to { beforePlayback(); playCatchup(activity, src, channel, row, row.endMs) }
            row.startMs <= now -> {
                options += "▶\uFE0E  Watch live" to watchLive
                if (past || (src.type == SourceType.XTREAM && row.startLocal.isNotBlank() && row.archive))
                    options += "⟲  Start over from the beginning" to { beforePlayback(); playCatchup(activity, src, channel, row, now) }
                options += "●  Record until it ends" to {
                    LiveTvScheduler.scheduleRecording(activity, src.id, channel, row.title, now, row.endMs)
                    Toast.makeText(activity, "Recording started. Find it in Downloads › Live TV recordings. If your account allows one stream at a time, watching another channel from it can stop the recording.", Toast.LENGTH_LONG).show()
                }
            }
            else -> {
                options += "◷  Remind me 2 minutes before" to { remind(activity, src, channel, row) }
                options += "●  Record this programme" to {
                    LiveTvScheduler.scheduleRecording(activity, src.id, channel, row.title, row.startMs, row.endMs)
                    Toast.makeText(activity, "Recording scheduled for ${clock.format(Date(row.startMs))}. It starts automatically. If your account allows one stream at a time, watching another channel from it can stop the recording.", Toast.LENGTH_LONG).show()
                }
                options += "✕  Cancel reminder / recording" to {
                    LiveTvScheduler.cancel(activity, src.id, channel.uid, row.startMs)
                    Toast.makeText(activity, "Cancelled", Toast.LENGTH_SHORT).show()
                }
            }
        }
        if (options.isEmpty()) {
            Toast.makeText(activity, "This programme is not in the provider's catch-up archive", Toast.LENGTH_LONG).show()
            return
        }
        TvAlertBuilder(activity)
            // A message would hide the action list, so the description goes in the title.
            .setTitle(row.title + row.description.take(160).let { if (it.isBlank()) "" else "\n\n$it" })
            .setItems(options.map { it.first }.toTypedArray()) { _, which -> options[which].second() }
            .setNegativeButton("Back", null)
            .show()
    }

    fun remind(activity: AppCompatActivity, src: Source, channel: MediaEntry, row: Row) {
        LiveTvScheduler.scheduleReminder(activity, src.id, channel, row.title, row.startMs)
        Toast.makeText(activity, "Reminder set for ${row.title.ifBlank { channel.name }} at " +
            DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(row.startMs)), Toast.LENGTH_SHORT).show()
    }

    fun playCatchup(activity: AppCompatActivity, src: Source, channel: MediaEntry, row: Row, untilMs: Long) {
        val minutes = (((untilMs.coerceAtLeast(row.endMs)) - row.startMs + 59_999L) / 60_000L).toInt()
        val url = runCatching {
            if (src.type == SourceType.M3U) M3uCatchup.url(channel, row.startMs, untilMs.coerceAtLeast(row.endMs))
                ?: error("This channel has no catch-up")
            else XtreamProvider(src).catchupUrl(channel.id, row.startLocal, minutes)
        }.getOrElse {
            Toast.makeText(activity, UserError.text(it, "Catch-up is not available"), Toast.LENGTH_LONG).show(); return
        }
        activity.startActivity(Intent(activity, VlcFallbackActivity::class.java)
            .putExtra(VlcFallbackActivity.EXTRA_URL, url)
            .putExtra(VlcFallbackActivity.EXTRA_TITLE, "${channel.name} · ${row.title}")
            .putExtra(VlcFallbackActivity.EXTRA_SOURCE_ID, src.id)
            .putExtra(VlcFallbackActivity.EXTRA_SOURCE_TYPE, src.type.name)
            .putExtra(VlcFallbackActivity.EXTRA_KIND, Kind.MOVIE.name)
            .putExtra(VlcFallbackActivity.EXTRA_ITEM_UID, "catchup:${channel.uid}:${row.startMs}")
            .putExtra(VlcFallbackActivity.EXTRA_ITEM_ID, "catchup:${channel.id}:${row.startMs}")
            .putExtra(VlcFallbackActivity.EXTRA_CATEGORY_ID, channel.categoryId)
            .putExtra(VlcFallbackActivity.EXTRA_ALLOW_HTTP, true)
            .putExtra(VlcFallbackActivity.EXTRA_PRIMARY_ATTEMPT, false))
    }
}

package com.techgorb.iptv.nativeapp.ui

import android.os.Bundle
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.techgorb.iptv.nativeapp.data.LiveTvScheduler
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.OfflineContentStore
import com.techgorb.iptv.nativeapp.data.OfflineDownloadManager
import com.techgorb.iptv.nativeapp.data.OfflineDownloadProgressStore
import com.techgorb.iptv.nativeapp.data.OfflineDownloadWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** OTT download queue with live WorkManager progress and per-item controls. */
class DownloadsActivity : AppCompatActivity() {
    private lateinit var content: LinearLayout
    private var latestWorks: List<WorkInfo> = emptyList()
    private var lastWorkStructureSignature = ""
    private val progressViews = LinkedHashMap<String, ProgressViews>()
    private val progressHandler = Handler(Looper.getMainLooper())

    private data class ProgressValues(
        val bytes: Long,
        val total: Long,
        val percent: Int,
        val format: String,
        val speedBytesPerSecond: Long,
        val etaSeconds: Long,
        val resumeNotice: String
    )

    private data class ProgressViews(
        val key: String,
        val workId: String,
        val sourceId: Long,
        val kind: Kind,
        val uid: String,
        val status: String,
        val amount: TextView,
        val bar: ProgressBar,
        val detail: TextView
    )

    private val progressTicker = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            refreshProgressViews()
            progressHandler.postDelayed(this, 850L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val scroll = ScrollView(this).apply { setBackgroundColor(MobileUi.BG); isFillViewport = true }
        content = MobileUi.vertical(this, 18)
        scroll.addView(content)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(MobileUi.BG) }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(MobileNavigation.create(this, "Home"), LinearLayout.LayoutParams(-1, -2))
        setContentView(root)

        WorkManager.getInstance(applicationContext)
            .getWorkInfosByTagLiveData(OfflineDownloadManager.TAG_ALL)
            .observe(this) { infos ->
                val updated = infos.orEmpty()
                val signature = updated.sortedBy { it.id.toString() }.joinToString("|") { work ->
                    val identityTag = work.tags.firstOrNull { it.startsWith("iptv_download_meta_") }.orEmpty()
                    "${work.id}:${work.state}:$identityTag"
                }
                latestWorks = updated
                if (signature != lastWorkStructureSignature) {
                    lastWorkStructureSignature = signature
                    render()
                } else {
                    // WorkManager progress callbacks can be frequent. Update the
                    // existing views in place; rebuilding the whole screen here
                    // causes visible flicker and can make the bar appear blank.
                    refreshProgressViews()
                }
            }
        render()
    }

    override fun onStart() {
        super.onStart()
        progressHandler.removeCallbacks(progressTicker)
        progressHandler.post(progressTicker)
    }

    override fun onStop() {
        progressHandler.removeCallbacks(progressTicker)
        super.onStop()
    }

    private data class QueueRow(
        val work: WorkInfo,
        val sourceId: Long,
        val kind: Kind,
        val uid: String,
        val title: String,
        val parentTitle: String,
        val status: String,
        val paused: Boolean,
        val bytes: Long,
        val total: Long,
        val percent: Int,
        val format: String,
        val speedBytesPerSecond: Long,
        val etaSeconds: Long,
        val createdAt: Long
    )

    private fun queueRows(): List<QueueRow> {
        val rows = latestWorks.mapNotNull { work ->
            val metadata = OfflineDownloadManager.metadataFor(this, work) ?: return@mapNotNull null
            val sourceId = metadata.sourceId
            val uid = metadata.uid
            val kind = metadata.kind
            val paused = OfflineDownloadManager.isPaused(this, sourceId, kind, uid)
            val status = when (work.state) {
                WorkInfo.State.RUNNING -> "Downloading"
                WorkInfo.State.ENQUEUED -> if (paused) "Paused" else "Queued"
                WorkInfo.State.BLOCKED -> if (paused) "Paused" else "Waiting"
                WorkInfo.State.CANCELLED -> if (paused) "Paused" else "Interrupted"
                WorkInfo.State.FAILED -> "Failed"
                WorkInfo.State.SUCCEEDED -> return@mapNotNull null
            }
            QueueRow(
                work, sourceId, kind, uid,
                metadata.title.ifBlank { "Offline media" },
                metadata.parentSeriesTitle,
                status, paused,
                work.progress.getLong(OfflineDownloadWorker.KEY_PROGRESS_BYTES, 0L).coerceAtLeast(0L),
                work.progress.getLong(OfflineDownloadWorker.KEY_TOTAL_BYTES, 0L).coerceAtLeast(0L),
                work.progress.getInt(OfflineDownloadWorker.KEY_PROGRESS_PERCENT, -1),
                work.progress.getString(OfflineDownloadWorker.KEY_PROGRESS_FORMAT).orEmpty(),
                work.progress.getLong(OfflineDownloadWorker.KEY_SPEED_BYTES_PER_SECOND, 0L).coerceAtLeast(0L),
                work.progress.getLong(OfflineDownloadWorker.KEY_ETA_SECONDS, -1L),
                metadata.createdAt
            )
        }
        return rows.filter { "${it.sourceId}:${it.kind.name}:${it.uid}" !in cancelledKeys }
            .groupBy { "${it.sourceId}:${it.kind.name}:${it.uid}" }
            .values.mapNotNull { group ->
                // The live job wins: a running download must never show as an old stopped one
                // (that showed Resume while it was downloading, and Cancel hit the wrong job).
                group.maxWithOrNull(compareBy<QueueRow> {
                    when (it.status) { "Downloading" -> 5; "Queued" -> 4; "Waiting" -> 3; "Paused" -> 2; else -> 1 }
                }.thenBy { it.createdAt })
            }.sortedWith(compareBy<QueueRow> { it.status == "Downloading" }.thenBy { it.createdAt })
    }

    /** Rebuilt after every change; on TV the selection stays on the row you were on. */
    private fun render() {
        if (!::content.isInitialized) { renderRows(); return }
        TvFocus.rebuildKeepingPlace(content, null) { renderRows() }
    }

    private fun renderRows() {
        if (!::content.isInitialized || isFinishing || isDestroyed) return
        content.removeAllViews()
        progressViews.clear()
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val titleStack = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleStack.addView(MobileUi.text(this, "Downloads", 27f, true))
        header.addView(MobileUi.iconButton(this, com.techgorb.iptv.nativeapp.R.drawable.ic_ui_back, "Back") { finish() },
            LinearLayout.LayoutParams(MobileUi.dp(this, 42), MobileUi.dp(this, 42)).apply { marginEnd = MobileUi.dp(this@DownloadsActivity, 6) })
        header.addView(titleStack, LinearLayout.LayoutParams(0, -2, 1f))
        content.addView(header)
        addStorageBar()

        val rows = queueRows()
        section("IN PROGRESS · ${rows.size}")
        if (rows.isEmpty()) {
            emptyCard("Nothing in your download queue", "Select Download on any movie or episode.")
        } else rows.forEach(::renderQueueRow)

        val completed = runCatching { OfflineContentStore.records(this) }.getOrDefault(emptyList())
        section("READY TO WATCH OFFLINE · ${completed.size}")
        if (completed.isEmpty()) {
            emptyCard("No completed downloads yet", "Finished downloads show here.")
        } else {
            completed.take(30).forEach { record ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = MobileUi.card(this@DownloadsActivity, 13)
                    setPadding(MobileUi.dp(this@DownloadsActivity, 13), MobileUi.dp(this@DownloadsActivity, 11), MobileUi.dp(this@DownloadsActivity, 13), MobileUi.dp(this@DownloadsActivity, 11))
                }
                val text = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                text.addView(MobileUi.text(this, record.title, 13.5f, true).apply { maxLines = 2 })
                val parent = record.parentSeriesTitle.takeIf { it.isNotBlank() }?.let { "$it · " }.orEmpty()
                val storageLabel = if (record.storageKind == "CACHE") "segmented offline" else "file"
                text.addView(MobileUi.text(this, "${parent}${record.kind.name.lowercase().replaceFirstChar { it.uppercase() }} · ${formatBytes(record.bytes)} · $storageLabel", 11f).apply { setTextColor(MobileUi.MUTED) })
                row.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
                val play = MobileUi.button(this, "▶\uFE0E") { openOfflineRecord(record) }.apply {
                    contentDescription = "Play ${record.title} offline"
                }
                row.addView(play, LinearLayout.LayoutParams(MobileUi.dp(this, 42), MobileUi.dp(this, 42)))
                row.isClickable = true
                row.isFocusable = true
                row.contentDescription = "Play ${record.title} offline. Swipe left or long-press to delete."
                row.setOnClickListener { openOfflineRecord(record) }
                row.setOnLongClickListener { confirmDeleteOfflineRecord(record); true }
                content.addView(SwipeToDelete.wrap(this, row) { restore -> confirmDeleteOfflineRecord(record, restore) },
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@DownloadsActivity, 7) })
            }
            if (completed.size > 30) {
                content.addView(MobileUi.text(this, "Latest 30 · all in Offline content", 11f).apply { setTextColor(MobileUi.MUTED) },
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@DownloadsActivity, 6) })
            }
        }
        val unavailable = runCatching { OfflineContentStore.unavailableRecords(this) }.getOrDefault(emptyList())
        if (unavailable.isNotEmpty()) {
            section("NEEDS ATTENTION · ${unavailable.size}")
            content.addView(MobileUi.text(this,
                "Files missing. Select a title to remove it.", 11.5f
            ).apply { setTextColor(MobileUi.MUTED) }, LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = MobileUi.dp(this@DownloadsActivity, 5)
            })
            unavailable.take(20).forEach { record ->
                val state = OfflineContentStore.storageState(this, record)
                val stateLabel = when (state) {
                    OfflineContentStore.StorageState.MISSING -> "Offline bytes missing"
                    OfflineContentStore.StorageState.UNREADABLE -> "Storage check failed"
                    OfflineContentStore.StorageState.AVAILABLE -> "Available"
                }
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = MobileUi.card(this@DownloadsActivity, 13)
                    setPadding(MobileUi.dp(this@DownloadsActivity, 13), MobileUi.dp(this@DownloadsActivity, 11),
                        MobileUi.dp(this@DownloadsActivity, 13), MobileUi.dp(this@DownloadsActivity, 11))
                }
                card.addView(MobileUi.text(this, record.title, 13.5f, true).apply { maxLines = 2 })
                card.addView(MobileUi.text(this,
                    "${record.kind.name.lowercase().replaceFirstChar { it.uppercase() }} · $stateLabel · select to remove",
                    11f
                ).apply { setTextColor(MobileUi.DANGER) }, LinearLayout.LayoutParams(-1, -2).apply {
                    topMargin = MobileUi.dp(this@DownloadsActivity, 4)
                })
                card.isClickable = true
                card.setOnClickListener { confirmDeleteOfflineRecord(record) }
                content.addView(card, LinearLayout.LayoutParams(-1, -2).apply {
                    topMargin = MobileUi.dp(this@DownloadsActivity, 7)
                })
            }
            if (unavailable.size > 20) {
                content.addView(MobileUi.text(this, "Showing the latest 20 entries needing attention.", 10.5f)
                    .apply { setTextColor(MobileUi.MUTED) })
            }
        }
        val offlineBrowse = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        offlineBrowse.addView(MobileUi.button(this, "Downloaded movies") {
            startActivity(android.content.Intent(this, MobileAllLibraryActivity::class.java)
                .putExtra("kind", Kind.MOVIE.name).putExtra("openOffline", true))
        }, LinearLayout.LayoutParams(0, MobileUi.dp(this, 44), 1f).apply { marginEnd = MobileUi.dp(this@DownloadsActivity, 5) })
        offlineBrowse.addView(MobileUi.button(this, "Downloaded series") {
            startActivity(android.content.Intent(this, MobileAllLibraryActivity::class.java)
                .putExtra("kind", Kind.SERIES.name).putExtra("openOffline", true))
        }, LinearLayout.LayoutParams(0, MobileUi.dp(this, 44), 1f).apply { marginStart = MobileUi.dp(this@DownloadsActivity, 5) })
        content.addView(offlineBrowse, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@DownloadsActivity, 12) })
        val recordings = LiveTvScheduler.recordings(this)
        content.addView(MobileUi.button(this, "Live TV recordings (${recordings.size})") { showRecordings() },
            LinearLayout.LayoutParams(-1, MobileUi.dp(this, 44)).apply { topMargin = MobileUi.dp(this@DownloadsActivity, 8) })
    }

    private fun showRecordings() {
        val files = LiveTvScheduler.recordings(this)
        if (files.isEmpty()) {
            android.widget.Toast.makeText(this, "No recordings yet. Use Live TV › Full guide › Record.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val labels = files.map { "${it.name.removeSuffix(".ts").removeSuffix(".mp4")}  ·  ${android.text.format.Formatter.formatShortFileSize(this, it.length())}" }
        TvAlertBuilder(this)
            .setTitle("Recordings")
            .setItems(labels.toTypedArray()) { _, which ->
                val file = files[which]
                TvAlertBuilder(this)
                    .setTitle(file.name.removeSuffix(".ts"))
                    .setItems(arrayOf("Play", "Delete")) { _, action ->
                        if (action == 0) startActivity(android.content.Intent(this, VlcFallbackActivity::class.java)
                            .putExtra(VlcFallbackActivity.EXTRA_URL, android.net.Uri.fromFile(file).toString())
                            .putExtra(VlcFallbackActivity.EXTRA_TITLE, file.name.removeSuffix(".ts"))
                            .putExtra(VlcFallbackActivity.EXTRA_KIND, Kind.MOVIE.name)
                            .putExtra(VlcFallbackActivity.EXTRA_ITEM_UID, "recording:${file.name}")
                            .putExtra(VlcFallbackActivity.EXTRA_ITEM_ID, "recording:${file.name}")
                            .putExtra(VlcFallbackActivity.EXTRA_PRIMARY_ATTEMPT, false)
                            .putExtra("offlineOnly", true))
                        else TvAlertBuilder(this)
                            .setTitle("Delete ‘${file.name.removeSuffix(".ts").removeSuffix(".mp4")}’?")
                            .setMessage("The recording (${android.text.format.Formatter.formatShortFileSize(this, file.length())}) is removed from this device. This can't be undone.")
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Delete") { _, _ ->
                                if (file.delete()) android.widget.Toast.makeText(this, "Recording deleted", android.widget.Toast.LENGTH_SHORT).show()
                                // Back to the (shorter) list of recordings, not the top of Downloads.
                                if (LiveTvScheduler.recordings(this).isNotEmpty()) showRecordings()
                            }.show()
                    }
                    .setNegativeButton("Back", null)
                    .show()
            }
            .setNegativeButton("Close", null)
            .show()
    }



    private fun openOfflineRecord(record: com.techgorb.iptv.nativeapp.data.OfflineRecord) {
        startActivity(Intent(this, MobilePlayerActivity::class.java)
            .putExtra("sourceId", record.sourceId)
            .putExtra("itemId", record.uid)
            .putExtra("kind", record.kind.name)
            .putExtra("title", record.title)
            .putExtra("offlineOnly", true))
    }

    private fun confirmDeleteOfflineRecord(record: com.techgorb.iptv.nativeapp.data.OfflineRecord, restore: () -> Unit = {}) {
        val active = PlayerBackgroundRuntime.snapshot()
        val isCurrentlyPlaying = active?.offline == true && active.source.id == record.sourceId &&
            active.kind == record.kind && active.item.uid == record.uid
        if (isCurrentlyPlaying) {
            Toast.makeText(this, "Stop playback first.", Toast.LENGTH_LONG).show()
            restore()
            return
        }
        TvAlertBuilder(this)
            .setTitle("Delete ‘${record.title}’?")
            .setNegativeButton("Cancel") { _, _ -> restore() }
            .setOnCancelListener { restore() }
            .setPositiveButton("Delete") { _, _ ->
                lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            OfflineContentStore.remove(this@DownloadsActivity, record)
                            OfflineDownloadProgressStore.clear(this@DownloadsActivity, record.sourceId, record.kind, record.uid)
                        }
                        Toast.makeText(this@DownloadsActivity, "Offline download deleted", Toast.LENGTH_SHORT).show()
                        render()
                    } catch (error: Exception) {
                        Toast.makeText(this@DownloadsActivity,
                            UserError.text(error, "Could not delete the offline download"), Toast.LENGTH_LONG).show()
                    }
                }
            }
            .show()
    }

    /** "4.2 GB downloads · 18 GB free" with a usage bar. */
    private fun addStorageBar() {
        val used = runCatching { OfflineContentStore.records(this).sumOf { it.bytes.coerceAtLeast(0L) } }.getOrDefault(0L)
        val free = runCatching { android.os.StatFs(filesDir.absolutePath).availableBytes }.getOrDefault(0L)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = MobileUi.card(this@DownloadsActivity, 14)
            setPadding(MobileUi.dp(this@DownloadsActivity, 14), MobileUi.dp(this@DownloadsActivity, 11), MobileUi.dp(this@DownloadsActivity, 14), MobileUi.dp(this@DownloadsActivity, 12))
        }
        val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        line.addView(MobileUi.text(this, "${formatBytes(used)} used", 12.5f, true), LinearLayout.LayoutParams(0, -2, 1f))
        line.addView(MobileUi.text(this, "${formatBytes(free)} free", 12f).apply { setTextColor(MobileUi.MUTED) })
        card.addView(line)
        val total = (used + free).coerceAtLeast(1L)
        card.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progress = ((used * 1000L) / total).toInt().coerceIn(if (used > 0) 8 else 0, 1000)
            progressTintList = android.content.res.ColorStateList.valueOf(MobileUi.ACCENT)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(MobileUi.STROKE)
        }, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 6)).apply { topMargin = MobileUi.dp(this@DownloadsActivity, 8) })
        content.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@DownloadsActivity, 12) })
    }

    private fun renderQueueRow(item: QueueRow) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = MobileUi.card(this@DownloadsActivity, 15)
            setPadding(MobileUi.dp(this@DownloadsActivity, 13), MobileUi.dp(this@DownloadsActivity, 12), MobileUi.dp(this@DownloadsActivity, 13), MobileUi.dp(this@DownloadsActivity, 11))
        }
        val titleLine = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val names = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        names.addView(MobileUi.text(this, item.title, 14f, true).apply { maxLines = 2 })
        if (item.parentTitle.isNotBlank()) {
            names.addView(MobileUi.text(this, item.parentTitle, 10.5f).apply { setTextColor(MobileUi.MUTED); maxLines = 1 })
        }
        names.addView(MobileUi.text(this, "${item.kind.name.lowercase().replaceFirstChar { it.uppercase() }} · ${item.status}", 11f).apply {
            setTextColor(if (item.status == "Failed") MobileUi.DANGER else MobileUi.MUTED)
        })
        titleLine.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
        val initial = progressValues(item)
        val amount = MobileUi.text(this,
            if (initial.total > 0L) "${initial.percent}%" else if (initial.bytes > 0L) formatBytes(initial.bytes) else "Starting",
            12f, true).apply { setTextColor(MobileUi.ACCENT) }
        titleLine.addView(amount)
        card.addView(titleLine)
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            isIndeterminate = item.status == "Downloading" && initial.total <= 0L
            this.progress = initial.percent.coerceAtLeast(0)
            progressTintList = android.content.res.ColorStateList.valueOf(MobileUi.ACCENT)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(MobileUi.STROKE)
        }
        card.addView(progress, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 8)).apply { topMargin = MobileUi.dp(this@DownloadsActivity, 10) })
        val detail = MobileUi.text(this, progressDetail(item, initial), 11f).apply { setTextColor(MobileUi.MUTED) }
        card.addView(detail, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@DownloadsActivity, 6) })
        // The row's two actions, named for what they do now: Pause while it downloads or waits,
        // Resume once paused or interrupted, Retry after it failed; then Cancel download.
        val tvRow = TvFocus.isTv(this)
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = (if (tvRow) Gravity.START else Gravity.END) or Gravity.CENTER_VERTICAL
        }
        val resumable = item.status == "Paused" || item.status == "Failed" || item.status == "Interrupted"
        val pauseLabel = when {
            item.status == "Failed" -> "↻  Retry"
            resumable -> "▶  Resume"
            else -> "❚❚  Pause"
        }
        val pad = MobileUi.dp(this, if (tvRow) 16 else 13)
        val buttonHeight = MobileUi.dp(this, if (tvRow) 40 else 36)
        actions.addView(MobileUi.button(this, pauseLabel) { performAction(item, resume = resumable) }.apply {
            textSize = if (tvRow) 12.5f else 11.5f; setPadding(pad, 0, pad, 0)
            contentDescription = pauseLabel.substringAfter("  ") + " " + item.title
        }, LinearLayout.LayoutParams(-2, buttonHeight).apply { marginEnd = MobileUi.dp(this@DownloadsActivity, 8) })
        actions.addView(MobileUi.button(this, "✕  Cancel download") { cancelItem(item) }.apply {
            textSize = if (tvRow) 12.5f else 11.5f; setTextColor(MobileUi.DANGER); setPadding(pad, 0, pad, 0)
            contentDescription = "Cancel download of " + item.title
        }, LinearLayout.LayoutParams(-2, buttonHeight))
        card.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@DownloadsActivity, 8) })
        content.addView(SwipeToDelete.wrap(this, card, "Cancel") { restore ->
            TvAlertBuilder(this).setTitle("Cancel ‘${item.title}’?")
                .setPositiveButton("Cancel download") { _, _ -> cancelItem(item) }
                .setNegativeButton("Keep") { _, _ -> restore() }
                .setOnCancelListener { restore() }.show()
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@DownloadsActivity, 9) })
        progressViews[progressIdentity(item.sourceId, item.kind, item.uid)] = ProgressViews(
            key = progressIdentity(item.sourceId, item.kind, item.uid),
            workId = item.work.id.toString(), sourceId = item.sourceId, kind = item.kind, uid = item.uid,
            status = item.status, amount = amount, bar = progress, detail = detail
        )
    }

    private fun progressIdentity(sourceId: Long, kind: Kind, uid: String): String = "$sourceId:${kind.name}:$uid"

    private fun progressValues(item: QueueRow): ProgressValues = progressValues(
        item.sourceId, item.kind, item.uid, item.bytes, item.total, item.percent, item.format,
        item.speedBytesPerSecond, item.etaSeconds
    )

    private fun progressValues(
        sourceId: Long, kind: Kind, uid: String,
        workBytes: Long, workTotal: Long, workPercent: Int, workFormat: String,
        workSpeed: Long, workEta: Long
    ): ProgressValues {
        val saved = OfflineDownloadProgressStore.read(this, sourceId, kind, uid)
        val engine = saved?.engine.orEmpty()
        val partial = runCatching {
            val base = OfflineContentStore.stableFileBase(sourceId, kind, uid)
            File(OfflineContentStore.downloadsDirectory(this), "$base.download.part")
                .takeIf { it.isFile }?.length()?.coerceAtLeast(0L) ?: 0L
        }.getOrDefault(0L)
        // Use the active engine's own durable measurement. In particular, do not
        // combine old .part bytes with the Media3 cache after a fallback switch.
        val bytes = when (engine) {
            "media3_cache" -> saved?.downloadedBytes ?: workBytes
            "range_file" -> if (partial > 0L) partial else saved?.downloadedBytes ?: workBytes
            else -> maxOf(workBytes, saved?.downloadedBytes ?: 0L, partial)
        }.coerceAtLeast(0L)
        val format = saved?.format?.takeIf { it.isNotBlank() } ?: workFormat
        val segmented = format.equals("HLS", true) || format.equals("DASH", true) || format.equals("SmoothStreaming", true)
        val total = if (segmented) 0L else (saved?.totalBytes ?: 0L).takeIf { it > 0L } ?: workTotal.coerceAtLeast(0L)
        val percent = if (segmented) -1 else if (total > 0L) ((bytes.coerceAtMost(total) * 100L) / total).toInt().coerceIn(0, 100)
            else workPercent.coerceIn(-1, 100)
        // The durable snapshot is authoritative even when its value is zero/-1.
        // Falling back to WorkInfo on those values resurrected a stale speed/ETA
        // from the previous attempt immediately after a resume or worker stop.
        val speed = saved?.speedBytesPerSecond ?: workSpeed.coerceAtLeast(0L)
        val eta = saved?.etaSeconds ?: workEta
        val resumeNotice = saved?.resumeNotice.orEmpty()
        return ProgressValues(bytes, total, percent, format, speed, eta, resumeNotice)
    }

    private fun progressDetail(item: QueueRow, values: ProgressValues): String {
        val base = when {
            values.total > 0L -> "${formatBytes(values.bytes.coerceAtMost(values.total))} of ${formatBytes(values.total)} downloaded · ${values.percent}% · ${values.format.ifBlank { "media" }}"
            values.bytes > 0L -> "${formatBytes(values.bytes)} downloaded · ${values.format.ifBlank { "media" }} · total size not reported by provider"
            item.status == "Queued" || item.status == "Waiting" -> "Waiting for a download slot or network connection"
            item.status == "Paused" -> "Paused"
            item.status == "Interrupted" -> "Interrupted · select Resume"
            item.status == "Failed" -> item.work.outputData.getString(OfflineDownloadWorker.KEY_ERROR).orEmpty().ifBlank { "Download failed · retry available" }
            else -> "Connecting…"
        }
        val explained = if (values.resumeNotice.isNotBlank()) "$base · ${values.resumeNotice}" else base
        if (item.status != "Downloading") return explained
        val speed = if (values.speedBytesPerSecond > 0L) "${formatSpeed(values.speedBytesPerSecond)}" else "Measuring speed…"
        val eta = if (values.etaSeconds >= 0L) " · about ${formatDuration(values.etaSeconds)} remaining"
            else if (values.total > 0L) " · calculating time remaining" else " · time remaining unavailable for this stream format"
        return "$explained · $speed$eta"
    }

    private fun refreshProgressViews() {
        if (progressViews.isEmpty() || isFinishing || isDestroyed) return
        val workById = latestWorks.associateBy { it.id.toString() }
        progressViews.values.toList().forEach { views ->
            val work = workById[views.workId]
            val workBytes = work?.progress?.getLong(OfflineDownloadWorker.KEY_PROGRESS_BYTES, 0L)?.coerceAtLeast(0L) ?: 0L
            val workTotal = work?.progress?.getLong(OfflineDownloadWorker.KEY_TOTAL_BYTES, 0L)?.coerceAtLeast(0L) ?: 0L
            val workPercent = work?.progress?.getInt(OfflineDownloadWorker.KEY_PROGRESS_PERCENT, -1) ?: -1
            val workFormat = work?.progress?.getString(OfflineDownloadWorker.KEY_PROGRESS_FORMAT).orEmpty()
            val workSpeed = work?.progress?.getLong(OfflineDownloadWorker.KEY_SPEED_BYTES_PER_SECOND, 0L)?.coerceAtLeast(0L) ?: 0L
            val workEta = work?.progress?.getLong(OfflineDownloadWorker.KEY_ETA_SECONDS, -1L) ?: -1L
            val values = progressValues(views.sourceId, views.kind, views.uid,
                workBytes, workTotal, workPercent, workFormat, workSpeed, workEta)
            views.amount.text = when {
                values.total > 0L -> "${values.percent}%"
                values.bytes > 0L -> formatBytes(values.bytes)
                views.status == "Downloading" -> "Starting"
                else -> "—"
            }
            views.bar.isIndeterminate = views.status == "Downloading" && values.total <= 0L
            views.bar.progress = values.percent.coerceAtLeast(0)
            // Render the same figures in text so progress remains understandable
            // when the bar is narrow, animations are disabled, or Android delays updates.
            val syntheticRow = QueueRow(
                work ?: latestWorks.firstOrNull { it.id.toString() == views.workId } ?: return@forEach,
                views.sourceId, views.kind, views.uid, "", "", views.status, false,
                values.bytes, values.total, values.percent, values.format, values.speedBytesPerSecond, values.etaSeconds, 0L
            )
            views.detail.text = progressDetail(syntheticRow, values)
        }
    }

    private fun performAction(item: QueueRow, resume: Boolean) {
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (resume) OfflineDownloadManager.resume(this@DownloadsActivity, item.work)
                    else OfflineDownloadManager.pause(this@DownloadsActivity, item.work)
                }
                Toast.makeText(this@DownloadsActivity, if (resume) "Download resumed" else "Download paused", Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
                Toast.makeText(this@DownloadsActivity, "Could not update this download. Please refresh and try again.", Toast.LENGTH_LONG).show()
            }
        }
    }

    /** Cancelled here: hidden at once, while WorkManager stops the job. */
    private val cancelledKeys = HashSet<String>()

    private fun cancelItem(item: QueueRow) {
        val key = "${item.sourceId}:${item.kind.name}:${item.uid}"
        cancelledKeys += key
        render()
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { OfflineDownloadManager.cancel(this@DownloadsActivity, item.work) }
                Toast.makeText(this@DownloadsActivity, "Download cancelled and partial file removed", Toast.LENGTH_SHORT).show()
                // The job is gone by now; the title can be downloaded (and listed) again.
                kotlinx.coroutines.delay(4_000L)
                cancelledKeys -= key
            } catch (_: Exception) {
                cancelledKeys -= key
                render()
                Toast.makeText(this@DownloadsActivity, "Could not cancel this download", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun section(label: String) {
        content.addView(MobileUi.label(this, label), LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = MobileUi.dp(this@DownloadsActivity, 20); bottomMargin = MobileUi.dp(this@DownloadsActivity, 4)
        })
    }

    private fun emptyCard(title: String, subtitle: String) {
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = MobileUi.card(this@DownloadsActivity, 14); setPadding(MobileUi.dp(this@DownloadsActivity, 15), MobileUi.dp(this@DownloadsActivity, 15), MobileUi.dp(this@DownloadsActivity, 15), MobileUi.dp(this@DownloadsActivity, 15)) }
        panel.addView(MobileUi.text(this, title, 14f, true))
        panel.addView(MobileUi.text(this, subtitle, 11.5f).apply { setTextColor(MobileUi.MUTED) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@DownloadsActivity, 5) })
        content.addView(panel, LinearLayout.LayoutParams(-1, -2))
    }

    private fun formatSpeed(bytesPerSecond: Long): String = "${formatBytes(bytesPerSecond)}/s"

    private fun formatDuration(seconds: Long): String {
        val safe = seconds.coerceAtLeast(0L)
        val hours = safe / 3600L
        val minutes = (safe % 3600L) / 60L
        val remainingSeconds = safe % 60L
        return when {
            hours > 0L -> String.format(Locale.ROOT, "%dh %02dm", hours, minutes)
            minutes > 0L -> String.format(Locale.ROOT, "%dm %02ds", minutes, remainingSeconds)
            else -> "${remainingSeconds}s"
        }
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1024L * 1024L * 1024L -> String.format(Locale.ROOT, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
        bytes >= 1024L * 1024L -> String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format(Locale.ROOT, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}

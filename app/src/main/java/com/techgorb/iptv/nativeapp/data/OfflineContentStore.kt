package com.techgorb.iptv.nativeapp.data

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** Device-local offline catalogue. Adaptive stream URLs/headers are encrypted with Android Keystore. */
data class OfflineRecord(
    val sourceId: Long,
    val sourceName: String,
    val id: String,
    val uid: String,
    val kind: Kind,
    val title: String,
    val categoryId: String,
    val categoryName: String,
    val artwork: String,
    val extension: String,
    val parentSeriesKey: String,
    val parentSeriesTitle: String,
    val parentSeriesArtwork: String,
    val fileName: String,
    val bytes: Long,
    val completedAt: Long,
    /** FILE for the legacy/progressive file path; CACHE for Media3 adaptive/progressive downloads. */
    val storageKind: String = "FILE",
    val cacheId: String = "",
    val encryptedPlaybackInfo: String = "",
    val mimeType: String = "",
    /** custom for ProgressiveDownloader entries; uri for legacy/adaptive cache entries. */
    val cacheKeyMode: String = "uri"
) {
    fun mediaEntry(): MediaEntry = MediaEntry(
        sourceId = sourceId, id = id, kind = kind, categoryId = categoryId,
        categoryName = categoryName, name = title, artwork = artwork,
        extension = extension, parentId = parentSeriesKey, uid = uid
    )
}

object OfflineContentStore {
    private const val PREFS = "native_tv_offline"
    private const val KEY = "records"
    private const val BACKUP_KEY = "records_backup"
    private const val GROUP_PREFIX = "offline-series:"

    private fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).take(12).joinToString("") { "%02x".format(it.toInt() and 255) }

    fun downloadsDirectory(context: Context): File = File(context.filesDir, "downloads").apply { mkdirs() }

    /** Stable file identity for progressive files and stable cache identity for Media3 downloads. */
    fun stableFileBase(sourceId: Long, kind: Kind, uid: String): String = "media-${digest(keyFor(sourceId, kind, uid))}"
    fun stableCacheId(sourceId: Long, kind: Kind, uid: String): String = "offline-${digest(keyFor(sourceId, kind, uid))}"

    /** Removes only the resumable progressive staging file for one queued item. */
    fun partialBytes(context: Context, sourceId: Long, kind: Kind, uid: String): Long {
        val base = stableFileBase(sourceId, kind, uid)
        return File(downloadsDirectory(context), "$base.download.part").takeIf { it.isFile }?.length()?.coerceAtLeast(0L) ?: 0L
    }

    fun deletePartial(context: Context, sourceId: Long, kind: Kind, uid: String) {
        val base = stableFileBase(sourceId, kind, uid)
        File(downloadsDirectory(context), "$base.download.part").delete()
    }

    fun file(context: Context, record: OfflineRecord): File {
        require(record.storageKind == "FILE") { "This offline item is stored as segmented media, not a single file" }
        val root = downloadsDirectory(context).canonicalFile
        val target = File(root, record.fileName).canonicalFile
        require(target.path.startsWith(root.path + File.separator)) { "Invalid offline media path" }
        return target
    }

    private fun encodeRecord(record: OfflineRecord): JSONObject = JSONObject()
        .put("sourceId", record.sourceId).put("sourceName", record.sourceName)
        .put("id", record.id).put("uid", record.uid).put("kind", record.kind.name)
        .put("title", record.title).put("categoryId", record.categoryId).put("categoryName", record.categoryName)
        .put("artwork", record.artwork).put("extension", record.extension)
        .put("parentSeriesKey", record.parentSeriesKey).put("parentSeriesTitle", record.parentSeriesTitle)
        .put("parentSeriesArtwork", record.parentSeriesArtwork).put("fileName", record.fileName)
        .put("bytes", record.bytes).put("completedAt", record.completedAt)
        .put("storageKind", record.storageKind).put("cacheId", record.cacheId)
        .put("encryptedPlaybackInfo", record.encryptedPlaybackInfo).put("mimeType", record.mimeType)
        .put("cacheKeyMode", record.cacheKeyMode)

    private data class IndexEntry(val raw: Any, val record: OfflineRecord?)
    private data class IndexSnapshot(val rawJson: String, val entries: List<IndexEntry>, val recoveredFromBackup: Boolean)

    /**
     * Parse each row independently. A single malformed entry must never make the
     * entire offline library disappear, and writes must retain unknown rows.
     */
    private fun parseRecord(o: JSONObject): OfflineRecord? = runCatching {
        val kind = Kind.valueOf(o.optString("kind"))
        val storageKind = o.optString("storageKind", "FILE").ifBlank { "FILE" }
        val row = OfflineRecord(
            sourceId = o.optLong("sourceId"), sourceName = o.optString("sourceName"),
            id = o.optString("id"), uid = o.optString("uid"), kind = kind,
            title = o.optString("title"), categoryId = o.optString("categoryId"),
            categoryName = o.optString("categoryName"), artwork = o.optString("artwork"),
            extension = o.optString("extension"), parentSeriesKey = o.optString("parentSeriesKey"),
            parentSeriesTitle = o.optString("parentSeriesTitle"), parentSeriesArtwork = o.optString("parentSeriesArtwork"),
            fileName = o.optString("fileName"), bytes = o.optLong("bytes"), completedAt = o.optLong("completedAt"),
            storageKind = storageKind, cacheId = o.optString("cacheId"),
            encryptedPlaybackInfo = o.optString("encryptedPlaybackInfo"), mimeType = o.optString("mimeType"),
            // Older progressive Media3 records predate the explicit cacheKeyMode
            // field. They used the DownloadRequest ID as the progressive cache key,
            // while adaptive manifests used URI-derived keys. Infer that legacy mode
            // from the saved media extension/MIME so old offline movies remain playable.
            cacheKeyMode = o.optString("cacheKeyMode").takeIf { it == "custom" || it == "uri" }
                ?: if (storageKind == "CACHE" && (
                    o.optString("extension").equals("media", true) ||
                        o.optString("mimeType").startsWith("video/", true) ||
                        o.optString("mimeType").startsWith("audio/", true)
                    )) "custom" else "uri"
        )
        row.takeIf {
            it.sourceId > 0L && it.uid.isNotBlank() && it.kind != Kind.LIVE &&
                it.bytes >= 0L && it.completedAt >= 0L &&
                (it.storageKind == "FILE" && it.fileName.isNotBlank() ||
                    it.storageKind == "CACHE" && it.cacheId.isNotBlank() && it.encryptedPlaybackInfo.isNotBlank())
        }
    }.getOrNull()

    private fun decodeIndex(raw: String, recoveredFromBackup: Boolean): IndexSnapshot {
        val array = JSONArray(raw)
        val entries = ArrayList<IndexEntry>(array.length())
        for (i in 0 until array.length()) {
            val value = array.get(i)
            val record = (value as? JSONObject)?.let(::parseRecord)
            entries += IndexEntry(value, record)
        }
        return IndexSnapshot(raw, entries, recoveredFromBackup)
    }

    private fun snapshot(context: Context): IndexSnapshot? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val current = prefs.getString(KEY, null)
        val backup = prefs.getString(BACKUP_KEY, null)
        // A genuinely new installation has neither key. If the primary key is
        // missing but a recovery copy exists, restore from that copy rather than
        // presenting the library as empty.
        if (current == null && backup == null) return IndexSnapshot("[]", emptyList(), false)
        current?.let { runCatching { decodeIndex(it, false) }.getOrNull() }?.let { return it }
        val recovered = backup?.let { runCatching { decodeIndex(it, true) }.getOrNull() }
        if (recovered != null) {
            DownloadDebugLog.record(context, "OFFLINE_INDEX_RECOVERED", "source=backup preservedRows=${recovered.entries.size}")
            return recovered
        }
        DownloadDebugLog.record(context, "OFFLINE_INDEX_UNREADABLE", "currentAndBackup=invalid mutationBlocked=true")
        return null
    }

    enum class StorageState { AVAILABLE, MISSING, UNREADABLE }

    /**
     * A persisted index row is not discarded merely because storage verification fails.
     * MISSING means the file/cache namespace is absent; UNREADABLE means the underlying
     * storage/cache index could not be inspected. Both remain visible for diagnostics.
     */
    @OptIn(UnstableApi::class)
    fun storageState(context: Context, row: OfflineRecord): StorageState = try {
        val expectedBytes = row.bytes.coerceAtLeast(1L)
        when (row.storageKind) {
            "CACHE" -> {
                val actualBytes = OfflineMediaCache.cachedBytesStrict(context, row.cacheId)
                if (actualBytes >= expectedBytes) StorageState.AVAILABLE else {
                    DownloadDebugLog.record(context, "OFFLINE_CACHE_SIZE_MISMATCH",
                        "kind=${row.kind.name} expectedBytes=$expectedBytes actualBytes=$actualBytes")
                    StorageState.MISSING
                }
            }
            "FILE" -> file(context, row).let { savedFile ->
                val actualBytes = if (savedFile.isFile) savedFile.length().coerceAtLeast(0L) else 0L
                if (actualBytes >= expectedBytes) StorageState.AVAILABLE else {
                    DownloadDebugLog.record(context, "OFFLINE_FILE_SIZE_MISMATCH",
                        "kind=${row.kind.name} expectedBytes=$expectedBytes actualBytes=$actualBytes")
                    StorageState.MISSING
                }
            }
            else -> StorageState.MISSING
        }
    } catch (error: Exception) {
        DownloadDebugLog.record(context, "OFFLINE_STORAGE_CHECK_FAILED",
            "kind=${row.kind.name} storageKind=${row.storageKind} errorType=${error.javaClass.simpleName}")
        StorageState.UNREADABLE
    }

    @Synchronized
    fun indexedRecords(context: Context): List<OfflineRecord> = snapshot(context)?.entries.orEmpty()
        .mapNotNull { it.record }
        .sortedByDescending { it.completedAt }

    @Synchronized
    fun unavailableRecords(context: Context): List<OfflineRecord> = indexedRecords(context)
        .filter { storageState(context, it) != StorageState.AVAILABLE }

    /**
     * Saved titles that are really on the device. Checking them reads the index and every
     * saved file, so the answer is reused for a few seconds while the index is unchanged
     * (an episode list asks once per row; it was re-checking every download each time).
     */
    @Volatile private var recordsMemo: Triple<String?, Long, List<OfflineRecord>>? = null

    @Synchronized
    fun records(context: Context): List<OfflineRecord> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
        val now = android.os.SystemClock.elapsedRealtime()
        recordsMemo?.let { (index, at, list) -> if (index == raw && now - at in 0..3_000L) return list }
        val list = indexedRecords(context).filter { storageState(context, it) == StorageState.AVAILABLE }
        recordsMemo = Triple(raw, now, list)
        return list
    }

    @Synchronized
    fun find(context: Context, sourceId: Long, kind: Kind, uid: String): OfflineRecord? =
        records(context).firstOrNull { it.sourceId == sourceId && it.kind == kind && (it.uid == uid || it.id == uid) }

    @Synchronized
    fun contains(context: Context, sourceId: Long, kind: Kind, uid: String): Boolean =
        find(context, sourceId, kind, uid) != null

    /**
     * Rewrites only a successfully parsed index, stores a synchronous backup first,
     * and preserves unknown/malformed rows byte-for-byte at the JSON value level.
     * It is safer to fail a save than to replace an unreadable index with an empty one.
     */
    @Synchronized
    fun save(context: Context, record: OfflineRecord) {
        require(record.sourceId > 0L && record.uid.isNotBlank() && record.kind != Kind.LIVE) {
            "Invalid offline media identity"
        }
        require(record.storageKind == "FILE" && record.fileName.isNotBlank() ||
            record.storageKind == "CACHE" && record.cacheId.isNotBlank() && record.encryptedPlaybackInfo.isNotBlank()) {
            "Offline media storage information is incomplete"
        }
        val current = snapshot(context) ?: throw IllegalStateException(
            "The offline library index is damaged. It was not overwritten; restore a backup before saving more downloads."
        )
        val replaced = current.entries.mapNotNull { it.record }.filter { old ->
            old.sourceId == record.sourceId && old.kind == record.kind &&
                (old.uid == record.uid || (record.id.isNotBlank() && old.id.isNotBlank() && old.id == record.id)) &&
                !(old.storageKind == record.storageKind && old.fileName == record.fileName && old.cacheId == record.cacheId)
        }
        val array = JSONArray()
        current.entries.forEach { entry ->
            val old = entry.record
            val duplicate = old != null && old.sourceId == record.sourceId && old.kind == record.kind &&
                (old.uid == record.uid || (record.id.isNotBlank() && old.id.isNotBlank() && old.id == record.id))
            if (!duplicate) array.put(entry.raw)
        }
        array.put(encodeRecord(record))
        persistIndex(context, current.rawJson, array)
        // Old storage is deleted only after the new index entry is durable.
        replaced.forEach { deleteStorage(context, it) }
    }

    @Synchronized
    fun remove(context: Context, record: OfflineRecord) {
        val current = snapshot(context) ?: throw IllegalStateException(
            "The offline library index is damaged. Nothing was deleted; restore a backup before removing downloads."
        )
        val removed = current.entries.mapNotNull { it.record }.filter { old ->
            old.sourceId == record.sourceId && old.kind == record.kind &&
                (old.uid == record.uid || (record.id.isNotBlank() && old.id.isNotBlank() && old.id == record.id))
        }
        val array = JSONArray()
        current.entries.forEach { entry ->
            val old = entry.record
            val remove = old != null && old.sourceId == record.sourceId && old.kind == record.kind &&
                (old.uid == record.uid || (record.id.isNotBlank() && old.id.isNotBlank() && old.id == record.id))
            if (!remove) array.put(entry.raw)
        }
        persistIndex(context, current.rawJson, array)
        // Update the index first. If physical deletion fails, media becomes an
        // unindexed orphan rather than a visible library item with missing bytes.
        (removed.ifEmpty { listOf(record) }).forEach { deleteStorage(context, it) }
    }

    @OptIn(UnstableApi::class)
    private fun deleteStorage(context: Context, record: OfflineRecord) {
        when (record.storageKind) {
            "CACHE" -> runCatching { OfflineMediaCache.remove(context, record.cacheId) }
            "FILE" -> runCatching { file(context, record).delete() }
        }
    }

    private fun persistIndex(context: Context, previousJson: String, next: JSONArray) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.edit().putString(BACKUP_KEY, previousJson).commit()) {
            throw IllegalStateException("Could not protect the existing offline library index before updating it")
        }
        val nextJson = next.toString()
        if (!prefs.edit().putString(KEY, nextJson).commit()) {
            throw IllegalStateException("Could not save the offline library index. The previous version is retained as a backup.")
        }
        // Refresh the recovery copy only after the primary index has been committed.
        // If this optional refresh fails, the primary library remains valid and the
        // preceding backup is still available for recovery.
        if (!prefs.edit().putString(BACKUP_KEY, nextJson).commit()) {
            DownloadDebugLog.record(context, "OFFLINE_INDEX_BACKUP_REFRESH_FAILED", "primaryIndexCommitted=true")
        }
    }

    /** Movie files are individual tiles; offline episodes of one show collapse into one series tile. */
    fun libraryEntries(context: Context, kind: Kind, visibleSourceIds: List<Long>? = null): List<MediaEntry> {
        val all = records(context).filter { (visibleSourceIds == null || it.sourceId in visibleSourceIds) && it.kind == kind }
        if (kind == Kind.MOVIE || kind == Kind.LIVE) return all.map { it.mediaEntry() }
        val result = ArrayList<MediaEntry>()
        val groups = all.filter { it.parentSeriesTitle.isNotBlank() || it.parentSeriesKey.isNotBlank() }
            .groupBy { r -> "${r.sourceId}:${r.parentSeriesKey.ifBlank { r.parentSeriesTitle }}" }
        val groupedUids = groups.values.flatten().map { it.uid }.toSet()
        groups.forEach { (key, rows) ->
            val first = rows.maxByOrNull { it.completedAt } ?: return@forEach
            result += MediaEntry(first.sourceId, "offline-group-${digest(key)}", Kind.SERIES,
                first.categoryId, first.categoryName, first.parentSeriesTitle.ifBlank { first.title },
                artwork = first.parentSeriesArtwork.ifBlank { first.artwork },
                parentId = GROUP_PREFIX + key, uid = "offline-group-${digest(key)}")
        }
        all.filter { it.uid !in groupedUids }.forEach { result += it.mediaEntry() }
        return result.sortedByDescending { entry ->
            if (entry.parentId.startsWith(GROUP_PREFIX)) groups[entry.parentId.removePrefix(GROUP_PREFIX)].orEmpty().maxOfOrNull { it.completedAt } ?: 0L
            else all.firstOrNull { it.sourceId == entry.sourceId && it.uid == entry.uid }?.completedAt ?: 0L
        }
    }

    fun seriesGroupKey(sourceId: Long, parentSeriesKey: String, parentSeriesTitle: String): String =
        "$sourceId:${parentSeriesKey.ifBlank { parentSeriesTitle }}"

    fun offlineSeriesPrefix(): String = GROUP_PREFIX
    fun keyFor(sourceId: Long, kind: Kind, uid: String): String = "$sourceId:${kind.name}:$uid"
}

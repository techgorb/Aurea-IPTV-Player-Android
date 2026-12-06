package com.techgorb.iptv.nativeapp.data

import android.content.Context
import java.io.File
import java.security.MessageDigest

/** Keeps subtitle assets and sync offsets against a collision-resistant content identity. */
object SubtitleMemory {
    private fun prefs(context: Context) = context.getSharedPreferences("subtitle_memory", Context.MODE_PRIVATE)
    private fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    private fun key(sourceId: Long, itemUid: String) = "${sourceId}_${digest(itemUid)}"
    private fun legacyKey(sourceId: Long, itemUid: String) = "${sourceId}_${itemUid.hashCode().toUInt().toString(16)}"
    data class Saved(val file: File, val offsetMs: Long, val language: String = "en")

    @Synchronized
    fun save(context: Context, sourceId: Long, itemUid: String, file: File, offsetMs: Long = 0L, language: String = "en") {
        require(file.isFile) { "Subtitle file does not exist." }
        val p = prefs(context)
        val k = key(sourceId, itemUid)
        val old = legacyKey(sourceId, itemUid)
        val oldPath = if (old != k) p.getString("${old}_file", null) else null
        check(p.edit().putString("${k}_file", file.absolutePath)
            .putLong("${k}_offset", offsetMs.coerceIn(-300_000L, 300_000L))
            .putString("${k}_language", language.trim().lowercase().ifBlank { "en" }).commit()) {
            "Could not save subtitle preferences."
        }
        // Remove the legacy key only after the collision-resistant record is durable.
        if (old != k) {
            p.edit().remove("${old}_file").remove("${old}_offset").remove("${old}_language").apply()
            if (!oldPath.isNullOrBlank() && File(oldPath).absolutePath != file.absolutePath) {
                val oldFile = File(oldPath)
                runCatching {
                    val managedRoot = File(context.filesDir, "subtitles").canonicalPath + File.separator
                    if (oldFile.canonicalPath.startsWith(managedRoot) && oldFile.isFile) oldFile.delete()
                }
            }
        }
    }

    @Synchronized
    fun get(context: Context, sourceId: Long, itemUid: String): Saved? {
        val p = prefs(context)
        val k = key(sourceId, itemUid)
        var path = p.getString("${k}_file", null)
        var offset = p.getLong("${k}_offset", 0L)
        var language = p.getString("${k}_language", "en").orEmpty().ifBlank { "en" }
        if (path == null) {
            // One-time migration of the old 32-bit identity. Do not delete the old entry
            // until the new identity has been committed successfully.
            val old = legacyKey(sourceId, itemUid)
            path = p.getString("${old}_file", null)
            if (path != null) {
                offset = p.getLong("${old}_offset", 0L)
                language = p.getString("${old}_language", "en").orEmpty().ifBlank { "en" }
                if (p.edit().putString("${k}_file", path).putLong("${k}_offset", offset)
                        .putString("${k}_language", language).commit()) {
                    p.edit().remove("${old}_file").remove("${old}_offset").remove("${old}_language").apply()
                }
            }
        }
        if (path == null) return null
        val file = File(path)
        if (!file.isFile) {
            p.edit().remove("${k}_file").remove("${k}_offset").remove("${k}_language").apply()
            return null
        }
        return Saved(file, offset.coerceIn(-300_000L, 300_000L), language)
    }

    fun setOffset(context: Context, sourceId: Long, itemUid: String, offsetMs: Long) {
        val p = prefs(context)
        // Trigger legacy migration if necessary before writing the new offset.
        get(context, sourceId, itemUid)
        p.edit().putLong("${key(sourceId, itemUid)}_offset", offsetMs.coerceIn(-300_000L, 300_000L)).apply()
    }

    /** Remove preferences and only app-managed subtitle/cache files; never delete arbitrary user files. */
    @Synchronized
    fun remove(context: Context, sourceId: Long, itemUid: String): Boolean {
        val p = prefs(context)
        val keys = listOf(key(sourceId, itemUid), legacyKey(sourceId, itemUid)).distinct()
        var removed = false
        keys.forEach { k ->
            val path = p.getString("${k}_file", null)
            if (path != null) {
                val f = File(path)
                val managed = runCatching { f.canonicalPath.startsWith(File(context.filesDir, "subtitles").canonicalPath + File.separator) }.getOrDefault(false)
                if (managed && f.isFile) removed = f.delete() || removed
            }
            p.edit().remove("${k}_file").remove("${k}_offset").remove("${k}_language").apply()
        }
        val prefix = "subtitle-${sourceId}-${digest(itemUid)}"
        context.cacheDir.listFiles()?.filter { it.name.startsWith(prefix) && it.name.endsWith("-synced.srt") }
            ?.forEach { if (it.isFile) removed = it.delete() || removed }
        // Clean legacy generated cache identity too.
        val oldPrefix = "subtitle-${sourceId}-${itemUid.hashCode().toUInt().toString(16)}"
        context.cacheDir.listFiles()?.filter { it.name.startsWith(oldPrefix) && it.name.endsWith("-synced.srt") }
            ?.forEach { if (it.isFile) removed = it.delete() || removed }
        return removed
    }

    /** Generates a synced SRT from the untouched downloaded original; repeated adjustments never accumulate drift.
     * Timestamp scanning is deliberately regex-free because Android PatternNative failures were
     * observed in the downloaded-subtitle lifecycle on device.
     */
    fun syncedFile(context: Context, sourceId: Long, itemUid: String): File? {
        val saved = get(context, sourceId, itemUid) ?: return null
        if (saved.offsetMs == 0L) return saved.file
        val original = saved.file.readText(Charsets.UTF_8)
        fun shiftStamp(stamp: String): String? {
            val separator = when {
                stamp.lastIndexOf(',') >= 0 -> ','
                stamp.lastIndexOf('.') >= 0 -> '.'
                else -> return null
            }
            val dot = stamp.lastIndexOf(separator)
            if (dot <= 0) return null
            val clock = stamp.substring(0, dot).split(':')
            val fractionText = stamp.substring(dot + 1)
            if (clock.size != 3 || fractionText.length !in 1..3 ||
                clock.any { part -> part.isEmpty() || !part.all(Char::isDigit) } ||
                !fractionText.all(Char::isDigit)) return null
            val hours = clock[0].toLongOrNull() ?: return null
            val minutes = clock[1].toLongOrNull() ?: return null
            val seconds = clock[2].toLongOrNull() ?: return null
            if (minutes > 59 || seconds > 59 || hours > 999_999L) return null
            val millis = fractionText.padEnd(3, '0').toLongOrNull() ?: return null
            val total = ((hours * 3600L + minutes * 60L + seconds) * 1000L + millis + saved.offsetMs)
                .coerceAtLeast(0L)
            val shiftedHours = total / 3_600_000L
            val shiftedMinutes = (total / 60_000L) % 60L
            val shiftedSeconds = (total / 1_000L) % 60L
            val shiftedMillis = total % 1_000L
            return "%02d:%02d:%02d%s%03d".format(
                java.util.Locale.ROOT, shiftedHours, shiftedMinutes, shiftedSeconds, separator, shiftedMillis
            )
        }
        val adjusted = original.lineSequence().joinToString("\n") { line ->
            val arrow = line.indexOf("-->")
            if (arrow < 0) return@joinToString line
            val left = line.substring(0, arrow).trimEnd()
            val rightWithSettings = line.substring(arrow + 3)
            val rightTrimmed = rightWithSettings.trimStart()
            val right = rightTrimmed.takeWhile { !it.isWhitespace() }
            val shiftedLeft = shiftStamp(left) ?: return@joinToString line
            val shiftedRight = shiftStamp(right) ?: return@joinToString line
            val rightStart = rightWithSettings.indexOf(right)
            if (rightStart < 0) return@joinToString line
            line.substring(0, line.indexOf(left)) + shiftedLeft + " --> " +
                rightWithSettings.substring(0, rightStart) + shiftedRight + rightWithSettings.substring(rightStart + right.length)
        }
        val out = File(context.cacheDir, "subtitle-${sourceId}-${digest(itemUid)}-synced.${saved.file.extension.ifBlank { "srt" }}")
        out.writeText(adjusted, Charsets.UTF_8)
        return out
    }
}

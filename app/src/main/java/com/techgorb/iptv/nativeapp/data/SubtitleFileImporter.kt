package com.techgorb.iptv.nativeapp.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * Imports user-selected subtitle files and OpenSubtitles payloads into app-private storage.
 * Text parsing is shared by both paths, so a format accepted from OpenSubtitles is also
 * accepted by the phone file picker. Bitmap subtitle formats (VobSub/PGS) are rejected clearly.
 */
object SubtitleFileImporter {
    data class Imported(val file: File, val extension: String, val cueCount: Int, val displayName: String)

    private const val MAX_PICKED_BYTES = 16 * 1024 * 1024
    private const val MAX_TEXT_BYTES = 8 * 1024 * 1024
    private const val MAX_ARCHIVE_EXPANSION = 24 * 1024 * 1024
    private const val MAX_ARCHIVE_ENTRIES = 100

    private val extensionPriority = mapOf(
        "srt" to 120, "vtt" to 115, "ass" to 110, "ssa" to 105,
        "ttml" to 100, "dfxp" to 95, "smi" to 90, "sami" to 90,
        "sbv" to 85, "subviewer" to 85, "mpl" to 80, "mpl2" to 80,
        "sub" to 75, "lrc" to 70, "txt" to 10, "xml" to 10
    )

    fun importUri(context: Context, uri: Uri, contentKey: String): Imported {
        val resolver = context.contentResolver
        val displayName = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()?.take(180)?.ifBlank { null } ?: "Selected subtitle"
        val bytes = resolver.openInputStream(uri)?.use { readBounded(it, MAX_PICKED_BYTES) }
            ?: throw java.io.IOException("Android could not open the selected subtitle file.")
        return importBytes(context, bytes, contentKey, displayName)
    }

    /** Used by OpenSubtitles after the signed file GET; ZIP archives are safely unpacked. */
    fun importBytes(context: Context, inputBytes: ByteArray, contentKey: String, displayName: String = "Subtitle"): Imported {
        require(inputBytes.isNotEmpty()) { "The subtitle file is empty." }
        require(inputBytes.size <= MAX_PICKED_BYTES) { "Subtitle downloads must be 16 MB or smaller." }
        val selected = if (isZip(inputBytes)) selectArchiveSubtitle(inputBytes) else {
            val extension = extensionOf(displayName)
            Candidate(inputBytes, DownloadedSubtitleParser.detectFormat(inputBytes), extension, displayName)
        }
        val cues = runCatching { DownloadedSubtitleParser.parseBytes(selected.bytes) }
            .getOrElse { throw java.io.IOException("Could not parse ${selected.extension.ifBlank { "the selected" }} subtitle: ${it.message ?: "invalid subtitle data"}", it) }
        require(cues.isNotEmpty()) {
            "No readable text captions were found. Supported formats: SRT, WebVTT, ASS/SSA, TTML/DFXP, SAMI, SubViewer, SBV, MicroDVD, MPL2 and LRC. Bitmap VobSub/PGS files are not supported."
        }
        val extension = normalizeExtension(selected.format ?: DownloadedSubtitleParser.detectFormat(selected.bytes)
            ?: selected.extension.takeIf { it in extensionPriority } ?: "srt")
        val identity = sha256(contentKey.toByteArray(Charsets.UTF_8))
        val digest = sha256(selected.bytes).take(20)
        val directory = File(context.filesDir, "subtitles")
        if (!directory.exists() && !directory.mkdirs()) throw java.io.IOException("Could not create private subtitle storage.")
        val target = File(directory, "$identity-$digest.$extension")
        if (target.isFile && target.length() == selected.bytes.size.toLong()) {
            return Imported(target, extension, cues.size, displayName)
        }
        val temp = File(directory, "$identity-$digest.$extension.part")
        try {
            temp.outputStream().use { stream -> stream.write(selected.bytes); stream.flush() }
            if (target.exists() && !target.delete()) throw java.io.IOException("Could not replace the previous subtitle file.")
            if (!temp.renameTo(target)) throw java.io.IOException("Could not save the subtitle in app-private storage.")
        } finally {
            if (temp.exists()) temp.delete()
        }
        return Imported(target, extension, cues.size, displayName)
    }

    private data class Candidate(
        val bytes: ByteArray,
        val format: String?,
        val extension: String,
        val name: String
    )

    private fun selectArchiveSubtitle(archive: ByteArray): Candidate {
        var best: Candidate? = null
        var bestPriority = Int.MIN_VALUE
        var expanded = 0
        var entries = 0
        ZipInputStream(archive.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries++
                require(entries <= MAX_ARCHIVE_ENTRIES) { "Subtitle archive contains too many entries." }
                if (entry.isDirectory) {
                    zip.closeEntry()
                    continue
                }
                val bytes = readBounded(zip, MAX_TEXT_BYTES)
                expanded += bytes.size
                require(expanded <= MAX_ARCHIVE_EXPANSION) { "Subtitle archive expands beyond the 24 MB safety limit." }
                val name = entry.name.substringAfterLast('/')
                val extension = extensionOf(name)
                val format = DownloadedSubtitleParser.detectFormat(bytes)
                val rank = extensionPriority[extension] ?: extensionPriority[format.orEmpty()] ?: Int.MIN_VALUE
                if (rank > bestPriority && format != null) {
                    val valid = runCatching { DownloadedSubtitleParser.parseBytes(bytes).isNotEmpty() }.getOrDefault(false)
                    if (valid) {
                        best = Candidate(bytes, format, extension.ifBlank { format }, name)
                        bestPriority = rank
                    }
                }
                zip.closeEntry()
                if (bestPriority >= 115) break
            }
        }
        return best ?: throw java.io.IOException(
            "The ZIP archive contains no supported text subtitle. Supported: SRT, VTT, ASS/SSA, TTML/DFXP, SAMI, SubViewer, SBV, MicroDVD, MPL2 and LRC."
        )
    }

    private fun isZip(bytes: ByteArray): Boolean = bytes.size >= 4 &&
        bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() &&
        (bytes[2] == 3.toByte() || bytes[2] == 5.toByte() || bytes[2] == 7.toByte())

    private fun extensionOf(name: String): String = name.substringAfterLast('.', "")
        .lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }.take(12)

    private fun normalizeExtension(value: String): String = when (value.lowercase(Locale.ROOT)) {
        "ssa" -> "ssa"
        "ass" -> "ass"
        "sami" -> "sami"
        "smi" -> "smi"
        "mpl2" -> "mpl2"
        "mpl" -> "mpl"
        "subviewer", "subview" -> "subviewer"
        "sbv" -> "sbv"
        "ttml", "dfxp", "xml" -> value.lowercase(Locale.ROOT)
        "lrc" -> "lrc"
        "sub" -> "sub"
        "vtt" -> "vtt"
        else -> "srt"
    }

    private fun sha256(value: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(value).joinToString("") { "%02x".format(it) }

    private fun readBounded(input: InputStream, maximum: Int): ByteArray {
        val output = ByteArrayOutputStream(minOf(maximum, 64 * 1024))
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= maximum) { "Subtitle file exceeds the playback-safe size limit." }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }
}

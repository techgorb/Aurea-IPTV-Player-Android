import android.content.Context
import android.net.Uri
import com.techgorb.iptv.nativeapp.data.SubtitleFileImporter
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private fun checkThat(value: Boolean, message: String) {
    if (!value) error(message)
}

fun main() {
    val root = Files.createTempDirectory("aurea-subtitle-import-").toFile()
    try {
        val context = Context(root)
        val srt = """
            1
            00:00:01,000 --> 00:00:02,000
            Hello from subtitle importer

        """.trimIndent().toByteArray(Charsets.UTF_8)

        val direct = SubtitleFileImporter.importBytes(context, srt, "source-item", "direct.srt")
        checkThat(direct.extension == "srt", "Direct SRT import did not retain its format")
        checkThat(direct.cueCount == 1, "Direct SRT import did not produce one cue")
        checkThat(direct.file.isFile && direct.file.parentFile == File(root, "subtitles"), "Subtitle was not stored privately")

        val zipBytes = ByteArrayOutputStream().use { output ->
            ZipOutputStream(output).use { zip ->
                zip.putNextEntry(ZipEntry("readme.txt"))
                zip.write("Subtitle bundle".toByteArray())
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("English/episode.srt"))
                zip.write(srt)
                zip.closeEntry()
            }
            output.toByteArray()
        }
        val zipped = SubtitleFileImporter.importBytes(context, zipBytes, "source-item-zip", "download.zip")
        checkThat(zipped.extension == "srt" && zipped.cueCount == 1, "ZIP subtitle import failed to select a valid text entry")

        context.contentResolver.setSelectedFile(srt, "phone-picked.srt")
        val picked = SubtitleFileImporter.importUri(context, Uri(), "source-item-phone")
        checkThat(picked.displayName == "phone-picked.srt", "Phone picker did not retain the selected filename")
        checkThat(picked.cueCount == 1 && picked.file.isFile, "Phone picker did not share the working subtitle import path")

        val invalid = runCatching {
            SubtitleFileImporter.importBytes(context, byteArrayOf(0, 1, 2, 3), "bad", "image.bin")
        }.isFailure
        checkThat(invalid, "Unsupported binary subtitle data should be rejected")

        println("PASS: direct subtitle import, bounded ZIP extraction, phone document URI import, private storage and unsupported-file rejection")
    } finally {
        root.deleteRecursively()
    }
}

package com.techgorb.iptv.desktop.platform

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Where Aurea keeps its settings, library and log: the `data` folder beside Aurea.exe, so the whole folder can be
 * moved. Only where nothing can be saved there, such as in Program Files, it is %LOCALAPPDATA%\Aurea.
 */
class DataFolder(val root: File, val portable: Boolean) {
    val settings = File(root, "settings.json")
    val database = File(root, "library.db")
    val logs = File(root, "logs")
    val history = File(root, "history.json")
    /** Unlocks the saved logins; only in a folder that can be moved. */
    val key = File(root, "logins.key")
    /** Small copies of posters and logos; can be deleted at any time. */
    val pictures = File(root, "pictures")
    /** What TMDB told about titles. */
    val titles = File(root, "titles")
    /** What Downloads knows about its files, and the files themselves unless the user chose another folder. */
    val offline = File(root, "offline")
    val downloads = File(root, "downloads")
    private val playlists = File(root, "playlists")

    init {
        root.mkdirs()
        check(root.isDirectory) { "Aurea can't create its data folder" }
    }

    /**
     * Keeps Aurea's own copy of a playlist file, so it can be refreshed after the original is gone.
     * The saved address has no folder in it: a USB stick can get another drive letter.
     */
    fun importPlaylist(file: File): String {
        playlists.mkdirs()
        val copy = File(playlists, "playlist_${System.currentTimeMillis()}.m3u")
        try {
            file.inputStream().use { input -> copy.outputStream().use(input::copyTo) }
            if (copy.length() == 0L) throw java.io.IOException("The playlist file is empty")
        } catch (error: Exception) {
            copy.delete()
            throw error
        }
        return PLAYLIST_PREFIX + copy.name
    }

    fun playlist(address: String): File? = address.takeIf { it.startsWith(PLAYLIST_PREFIX) }
        ?.removePrefix(PLAYLIST_PREFIX)?.takeIf { name -> name.isNotBlank() && name.none { it == '/' || it == '\\' } && name != ".." }
        ?.let { File(playlists, it) }

    /** Removes copies that no source uses, such as a file that was chosen but not saved. */
    fun removeUnusedPlaylists(used: List<String>) {
        playlists.listFiles()?.filter { PLAYLIST_PREFIX + it.name !in used }?.forEach { it.delete() }
    }

    /** The data to go on with belongs to a copy of Aurea that is open. */
    class InUse : Exception()

    companion object {
        const val PLAYLIST_PREFIX = "file://aurea-playlists/"

        /** [exe] is Aurea.exe, or null when the app is run from its code. */
        fun choose(exe: File?, localAppData: String?, home: String): DataFolder {
            val beside = exe?.absoluteFile?.parentFile
            val local = File(localAppData?.takeIf { it.isNotBlank() }?.let(::File) ?: File(home, "AppData/Local"), "Aurea")
            if (beside == null) return DataFolder(local, portable = false)
            val data = File(beside, "data")
            // With portable.txt nothing is read from or written to this PC outside the folder.
            if (File(beside, "portable.txt").isFile) return DataFolder(data, portable = true)
            if (!canSave(data)) return DataFolder(local, portable = false)
            val pointer = File(local, LAST_FOLDER)
            if (!hasData(data)) {
                // A new version in a new folder goes on with what the last one had.
                val last = runCatching { File(pointer.readText().trim()) }.getOrNull()?.takeIf { it.isAbsolute && it != data }
                listOfNotNull(last, local).firstOrNull(::hasData)?.let { bringOver(it, data) }
            }
            runCatching { if (!pointer.isFile || pointer.readText() != data.path) { local.mkdirs(); pointer.writeText(data.path) } }
            return DataFolder(data, portable = true)
        }

        private const val LAST_FOLDER = "last-folder.txt"
        private fun hasData(folder: File) = File(folder, "library.db").isFile || File(folder, "settings.json").isFile
        private fun canSave(folder: File) = runCatching { folder.mkdirs(); File.createTempFile("check", null, folder).delete() }.getOrDefault(false)

        /** Copies sources, settings and history; the old folder stays as it is. All or nothing: a half copy would look like a new start. */
        private fun bringOver(from: File, to: File) {
            RandomAccessFile(File(from, "aurea.lock"), "rw").use { file ->
                val free = try { file.channel.tryLock() != null } catch (_: OverlappingFileLockException) { false } catch (_: IOException) { true }
                if (!free) throw InUse()
                val part = File(to.parentFile, "data.part")
                part.deleteRecursively(); check(part.mkdirs())
                try {
                    for (name in listOf("library.db", "library.db-wal", "settings.json", "history.json", "logins.key")) File(from, name).takeIf { it.isFile }?.let { old ->
                        // Without the old file's marks and rights: it is Aurea's own file here.
                        old.inputStream().use { input -> File(part, name).outputStream().use(input::copyTo) }
                    }
                    File(from, "playlists").takeIf { it.isDirectory }?.copyRecursively(File(part, "playlists"))
                    // The matches the user chose; everything else is asked for again.
                    File(from, "titles").listFiles { file -> file.name.startsWith("chosen-") }?.forEach { it.copyTo(File(part, "titles/${it.name}")) }
                    // The films themselves stay in the old folder: they are large, and are found there.
                    File(from, "offline").takeIf { it.isDirectory }?.copyRecursively(File(part, "offline"))
                    File(part, "offline/list.json").takeIf { it.isFile }?.let { list ->
                        val saved = org.json.JSONArray(list.readText())
                        (0 until saved.length()).map(saved::getJSONObject).filter { it.optString("folder").isEmpty() && (it.optString("state") == "DONE" || it.optLong("bytes") > 0) }.forEach { it.put("folder", File(from, "downloads").absolutePath) }
                        list.writeText(saved.toString())
                    }
                    part.listFiles()!!.sortedBy { it.name == "library.db" || it.name == "settings.json" }.forEach { Files.move(it.toPath(), File(to, it.name).toPath(), StandardCopyOption.REPLACE_EXISTING) }
                } finally { part.deleteRecursively() }
            }
        }

        fun forThisPc() = choose(
            System.getProperty("jpackage.app-path")?.let(::File), System.getenv("LOCALAPPDATA"), System.getProperty("user.home")
        )
    }
}

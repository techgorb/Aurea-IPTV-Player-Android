package com.techgorb.iptv.desktop.platform

import java.io.File

/**
 * Where Aurea keeps its settings, library and log: %LOCALAPPDATA%\Aurea, or the `data` folder
 * beside Aurea.exe when a file called portable.txt is there (for a USB stick).
 */
class DataFolder(val root: File, val portable: Boolean) {
    val settings = File(root, "settings.json")
    val database = File(root, "library.db")
    val logs = File(root, "logs")
    val history = File(root, "history.json")
    /** Small copies of posters and logos; can be deleted at any time. */
    val pictures = File(root, "pictures")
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

    companion object {
        const val PLAYLIST_PREFIX = "file://aurea-playlists/"

        /** [exe] is Aurea.exe, or null when the app is run from its code. */
        fun choose(exe: File?, localAppData: String?, home: String): DataFolder {
            val beside = exe?.absoluteFile?.parentFile
            if (beside != null && File(beside, "portable.txt").isFile) return DataFolder(File(beside, "data"), portable = true)
            val local = localAppData?.takeIf { it.isNotBlank() }?.let(::File) ?: File(home, "AppData/Local")
            return DataFolder(File(local, "Aurea"), portable = false)
        }

        fun forThisPc() = choose(
            System.getProperty("jpackage.app-path")?.let(::File), System.getenv("LOCALAPPDATA"), System.getProperty("user.home")
        )
    }
}

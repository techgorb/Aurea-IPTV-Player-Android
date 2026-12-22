package com.techgorb.iptv.desktop.platform

import com.techgorb.iptv.nativeapp.data.KeyValueStore
import java.io.File
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Why the library didn't open, in plain words. It is worked out without the app log: when the folder
 * can't be written, the log stays empty too. [details] has no addresses, logins or folder names.
 */
class LibraryProblem private constructor(val message: String, val details: String, /** Only then does a new library help. */ val damaged: Boolean) {
    companion object {
        fun of(error: Throwable, folder: DataFolder): LibraryProblem {
            val chain = generateSequence(error) { it.cause }.take(6).toList()
            fun says(vararg words: String) = chain.any { e -> words.any { "${e.javaClass.name} ${e.message}".contains(it, true) } }
            val free = runCatching { folder.root.usableSpace / (1024 * 1024) }.getOrDefault(-1)
            val writable = runCatching { File.createTempFile("check", null, folder.root).run { writeBytes(ByteArray(8192)); delete() } }.isSuccess
            val damaged = says("SQLITE_CORRUPT", "SQLITE_NOTADB", "another version of Aurea", "no such table", "no such column")
            val message = when {
                says("SQLITE_FULL") || free in 0..50 -> "This PC's disk is full. Free some space, then try again."
                !writable -> "Windows doesn't let Aurea save files in its own folder. Antivirus or company rules may be blocking it."
                says("UnsatisfiedLink", "NativeLibrary", "native library", "NoClassDef", "ExceptionInInitializer") ->
                    "Windows didn't let Aurea load one of its parts. Antivirus or company rules may be blocking it, or files are missing: unzip Aurea again."
                says("SQLITE_BUSY", "SQLITE_LOCKED") -> "Another program is using the library. Close other copies of Aurea, or restart the PC, then try again."
                says("LIBRARY_HELD", "READONLY") -> "Another program is holding the library file, such as a backup or antivirus program. Your library is still there. Restart the PC, then try again."
                says("another version of Aurea") -> "The library was saved by another version of Aurea."
                damaged -> "The library file is damaged."
                else -> "Something unexpected went wrong. Restarting the PC may help."
            }
            val code = chain.firstNotNullOfOrNull { Regex("SQLITE_[A-Z_]+").find(it.message.orEmpty())?.value }
            return LibraryProblem(message, "${chain.joinToString(" < ") { it.javaClass.simpleName }} code=${code ?: "none"} writable=$writable freeMB=$free ${LibraryFile(folder).state()}", damaged)
        }

        /** Puts the old library aside, so an empty one is made. Nothing is deleted. */
        fun putAside(folder: DataFolder, settings: KeyValueStore) {
            val name = "library-old-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".db"
            // The main file first: if that fails, everything stays as it was.
            for (end in listOf("", "-wal", "-shm")) File(folder.database.path + end).takeIf { it.exists() }?.let { Files.move(it.toPath(), File(folder.root, name + end).toPath()) }
            // New sources get the old numbers again.
            for (id in 1..200) listOf("enabled", "refreshed_at", "linked_api", "guide", "guide_found", "guide_at").forEach { settings.remove("source.$id.$it") }
        }
    }
}

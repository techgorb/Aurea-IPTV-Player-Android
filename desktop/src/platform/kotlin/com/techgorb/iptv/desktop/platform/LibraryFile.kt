package com.techgorb.iptv.desktop.platform

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.AccessDeniedException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Windows can refuse to write to the library although its folder is fine: the file was marked read-only, belongs to
 * another account, or a backup or antivirus program holds it. SQLite then opens it for reading only and fails later.
 */
class LibraryFile(private val folder: DataFolder, private val writable: (File) -> Boolean = ::canWrite, private val note: (String) -> Unit = {}) {
    private val parts get() = listOf("", "-wal", "-shm").map { File(folder.database.path + it) }.filter { it.exists() }

    /** Opens the library with [open], first making its files writable where needed. */
    fun <T> use(open: () -> T): T {
        if (parts.any { !writable(it) }) {
            note(state())
            free()
            // A program that only looks at it is done soon.
            for (wait in listOf(300L, 700L, 1500L)) { if (parts.all(writable)) break; Thread.sleep(wait); free() }
            if (!parts.all(writable)) renew()
        }
        return try { open() } catch (error: Exception) {
            if (generateSequence<Throwable>(error) { it.cause }.take(6).none { "READONLY" in it.message.orEmpty() }) throw error
            note(state())
            renew()
            open()
        }
    }

    private fun free() = parts.filterNot(writable).forEach { runCatching { it.setWritable(true) } }

    /**
     * Goes on with a copy, which is Aurea's own file with the folder's normal rights. The old files stay beside it.
     * The -shm file is only an index that SQLite makes again.
     */
    private fun renew() {
        if (!folder.database.exists()) return
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmssSSS"))
        val copies = parts.filterNot { it.path.endsWith("-shm") }.map { old -> old to File(old.path + ".new").also { Files.copy(old.toPath(), it.toPath(), StandardCopyOption.REPLACE_EXISTING); it.setWritable(true) } }
        val moved = mutableListOf<Pair<File, File>>()
        try {
            for (old in parts) File(folder.root, "library-locked-$stamp.db" + old.path.removePrefix(folder.database.path)).let { aside -> Files.move(old.toPath(), aside.toPath()); moved += old to aside }
            copies.forEach { (old, copy) -> Files.move(copy.toPath(), old.toPath()) }
        } catch (error: IOException) {
            // All or nothing: half a library would be worse.
            moved.forEach { (old, aside) -> runCatching { Files.move(aside.toPath(), old.toPath(), StandardCopyOption.REPLACE_EXISTING) } }
            copies.forEach { (_, copy) -> copy.delete() }
            throw IOException("LIBRARY_HELD: the library file can't be written or replaced", error)
        }
        note("copied")
    }

    /** For the log and the problem screen; without any names. */
    fun state(): String = parts.joinToString(" ") { file ->
        val name = file.path.removePrefix(folder.database.path).ifEmpty { "db" }
        val answer = try { Files.newByteChannel(file.toPath(), StandardOpenOption.READ, StandardOpenOption.WRITE).close(); "ok" }
            catch (_: AccessDeniedException) { "denied" } catch (_: NoSuchFileException) { "gone" } catch (error: Exception) { "held:${error.javaClass.simpleName}" }
        val marked = runCatching { Files.getAttribute(file.toPath(), "dos:readonly") }.getOrNull()
        val mine = runCatching { Files.getOwner(file.toPath()) == Files.getOwner(folder.root.toPath()) }.getOrNull()
        "$name=$answer,readonly=$marked,mine=$mine"
    }

    companion object {
        /** Asks for the same as SQLite does; changes nothing. */
        fun canWrite(file: File) = runCatching { RandomAccessFile(file, "rw").close() }.isSuccess
    }
}

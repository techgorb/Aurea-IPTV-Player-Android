package com.techgorb.iptv.desktop.platform

import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * Puts a new version in the place of the old one. Windows doesn't let a running program replace itself, so the new
 * version does it from its own folder. The user's data and portable.txt are never touched.
 */
object UpdateInstall {
    const val ROOM = "update"
    private val KEEP = setOf("data", "portable.txt")

    /** Returns whether the new version is in place; if not, everything is as it was. */
    fun replace(from: File, target: File, patience: Long = 90_000): Boolean {
        val room = File(target, "data/$ROOM")
        val ready = File(room, "ready"); val old = File(room, "old")
        val end = System.currentTimeMillis() + patience
        fun move(file: File, to: File) {
            while (true) try { Files.move(file.toPath(), to.toPath()); return }
                // Still open, or a virus scanner is looking at it.
                catch (error: IOException) { if (System.currentTimeMillis() > end) throw error; Thread.sleep(300) }
        }
        val moved = mutableListOf<Pair<File, File>>(); val placed = mutableListOf<File>()
        return try {
            ready.deleteRecursively(); old.deleteRecursively()
            check(ready.mkdirs() && old.mkdirs())
            // The slow part first; after this the folders only change their names.
            val parts = from.listFiles()!!.filter { it.name !in KEEP }
            check(parts.any { it.name == "Aurea.exe" })
            parts.forEach { it.copyRecursively(File(ready, it.name)) }
            // Folders with running files can't be moved, so nothing changes before Aurea has closed.
            for (part in parts.sortedBy { listOf("runtime", "app").indexOf(it.name).let { at -> if (at < 0) 9 else at } }) {
                val place = File(target, part.name)
                if (place.exists()) File(old, part.name).let { move(place, it); moved += it to place }
                placed += place
                move(File(ready, part.name), place)
            }
            true
        } catch (_: Exception) {
            placed.forEach { it.deleteRecursively() }
            moved.asReversed().forEach { (was, place) -> runCatching { Files.move(was.toPath(), place.toPath()) } }
            false
        }
    }

    fun start(exe: File, arguments: List<String>, at: File) {
        ProcessBuilder(listOf(exe.path) + arguments).directory(at).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).apply {
            // What one Aurea.exe tells its own second half must not reach another one.
            environment().keys.filter { it.contains("JPACKAGE", true) }.forEach { environment().remove(it) }
        }.start()
    }
}

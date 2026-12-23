package com.techgorb.iptv.desktop.data

import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Answers from the internet that are worth keeping: one small file each, and the ones used last in memory. Not for the UI thread. */
class JsonShelf(private val folder: File) {
    private val memory = object : LinkedHashMap<String, JSONObject?>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, JSONObject?>) = size > 2000
    }

    fun get(key: String): JSONObject? = synchronized(memory) {
        if (key in memory) memory[key] else runCatching { file(key).takeIf { it.isFile }?.let { JSONObject(it.readText()) } }.getOrNull().also { memory[key] = it }
    }

    fun put(key: String, value: JSONObject) { synchronized(memory) {
        memory[key] = value
        runCatching {
            folder.mkdirs()
            val next = File.createTempFile("new", null, folder)
            next.writeText(value.toString())
            Files.move(next.toPath(), file(key).toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    } }

    fun remove(key: String) { synchronized(memory) { memory[key] = null; file(key).delete() } }

    /** Removes what was saved longest ago when there is a lot. What the user chose has a name of its own and stays. */
    fun tidy(most: Int = 20_000) {
        val files = folder.listFiles()?.filterNot { it.name.startsWith(KEEP) } ?: return
        files.filter { it.name.startsWith("new") }.forEach { it.delete() }
        if (files.size > most) files.sortedByDescending { it.lastModified() }.drop(most * 3 / 4).forEach { it.delete() }
    }

    private fun file(key: String) = File(folder, (if (key.startsWith(KEEP)) KEEP else "") +
        MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).take(16).joinToString("") { "%02x".format(it) } + ".json")

    companion object { const val KEEP = "chosen-" }
}

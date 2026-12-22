package com.techgorb.iptv.desktop.platform

import com.techgorb.iptv.nativeapp.data.KeyValueStore
import org.json.JSONObject
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Settings in one small JSON file. A half-written file can't happen: each save replaces the whole file at once. */
class FileSettings(private val file: File, private val onError: (Exception) -> Unit = {}) : KeyValueStore, AutoCloseable {
    private val values = ConcurrentHashMap<String, Any>()
    private val writer = Executors.newSingleThreadScheduledExecutor { Thread(it, "aurea-settings").apply { isDaemon = true } }
    private val waiting = AtomicBoolean()

    init {
        if (file.isFile) runCatching {
            val saved = JSONObject(file.readText())
            saved.keys().forEach { values[it as String] = saved.get(it) }
        }.onFailure {
            // Unreadable: keep it aside and start with the defaults instead of not starting.
            values.clear()
            runCatching { Files.move(file.toPath(), File(file.path + ".unreadable").toPath(), StandardCopyOption.REPLACE_EXISTING) }
        }
    }

    override fun getString(key: String, default: String) = values[key] as? String ?: default
    override fun getBoolean(key: String, default: Boolean) = values[key] as? Boolean ?: default
    override fun getLong(key: String, default: Long) = (values[key] as? Number)?.toLong() ?: default
    override fun put(key: String, value: String) = set(key, value)
    override fun put(key: String, value: Boolean) = set(key, value)
    override fun put(key: String, value: Long) = set(key, value)
    override fun remove(key: String) { if (values.remove(key) != null) save() }

    private fun set(key: String, value: Any) { if (values.put(key, value) != value) save() }

    /** Changes made close together are written once. */
    private fun save() {
        if (waiting.compareAndSet(false, true)) writer.schedule(::write, 300, TimeUnit.MILLISECONDS)
    }

    @Synchronized
    private fun write() {
        waiting.set(false)
        try {
            val next = File(file.path + ".new")
            next.writeText(JSONObject(values.toSortedMap() as Map<*, *>).toString(2))
            try {
                Files.move(next.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(next.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (error: Exception) {
            onError(error)
        }
    }

    /** Writes what is still waiting. */
    override fun close() {
        writer.shutdownNow()
        if (waiting.get()) write()
    }
}

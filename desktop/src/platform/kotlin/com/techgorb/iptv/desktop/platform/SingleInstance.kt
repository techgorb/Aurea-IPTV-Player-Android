package com.techgorb.iptv.desktop.platform

import java.io.File
import java.io.RandomAccessFile

/**
 * Two copies of Aurea on the same data would overwrite each other's settings. The second one
 * asks the first to come to the front and closes.
 */
class SingleInstance(folder: File) {
    private val request = File(folder, "show-window")
    private val channel = runCatching { RandomAccessFile(File(folder, "aurea.lock"), "rw").channel }.getOrNull()
    private val lock = runCatching { channel?.tryLock() }
    /** Only a lock held by another copy counts: a problem with the file itself must not stop Aurea from opening. */
    val isFirst = channel == null || lock.isFailure || lock.getOrNull() != null

    init { if (isFirst) request.delete() }

    fun askFirstToShow() { runCatching { request.writeText("") } }
    /** True once after another copy was started. */
    fun takeShowRequest(): Boolean = request.exists() && request.delete()
}

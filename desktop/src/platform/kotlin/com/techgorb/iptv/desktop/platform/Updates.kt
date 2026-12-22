package com.techgorb.iptv.desktop.platform

import com.techgorb.iptv.nativeapp.data.KeyValueStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * New versions of the Windows app from the project's GitHub releases. They are pre-releases with a tag of their own,
 * so the Android apps, which ask for the latest full release, never see them.
 * [app] is the folder with Aurea.exe, or null where it can't be replaced from inside.
 */
class Updates(
    private val current: String, private val app: File?, private val folder: DataFolder, private val settings: KeyValueStore, private val log: AppLog,
    private val api: String = "https://api.github.com/repos/$REPO/releases?per_page=100",
    private val downloads: String = "https://github.com/$REPO/releases/download/",
) {
    data class Release(val version: String, val notes: String, val address: String, val size: Long, val sha256: String)
    sealed interface State {
        data object Nothing : State
        data object Checking : State
        data object Newest : State
        /** [asked]: the user looked for it, so it is shown even when it was skipped before. */
        data class Found(val release: Release, val asked: Boolean) : State
        data class Downloading(val release: Release, val percent: Int) : State
        /** Everything is there; it is put in place when Aurea restarts. */
        data class Ready(val release: Release) : State
        /** [loud]: something the user started went wrong, so it is said on every screen. */
        data class Problem(val words: String, val loud: Boolean) : State
    }

    private val now = MutableStateFlow<State>(State.Nothing)
    val state get() = now.asStateFlow()
    val canInstall get() = app != null
    var automatic: Boolean
        get() = settings.getBoolean("update.auto", true)
        set(value) = settings.put("update.auto", value)

    /** At most every 6 hours, quietly, and not for a version that was skipped. */
    suspend fun watch() { while (true) {
        val since = System.currentTimeMillis() - settings.getLong("update.checked")
        if (automatic && since !in 0 until 6 * 3_600_000L && now.value.let { it is State.Nothing || it is State.Newest || it is State.Problem && !it.loud }) check(asked = false)
        delay(600_000)
    } }

    suspend fun check(asked: Boolean) {
        if (now.value is State.Downloading || now.value is State.Ready) return
        if (asked) now.value = State.Checking
        settings.put("update.checked", System.currentTimeMillis())
        val newest = try { withContext(Dispatchers.IO) { newest() } } catch (cancel: CancellationException) { throw cancel } catch (error: Exception) {
            log.recordError("UPDATE", "CHECK_FAILED", error)
            if (asked) now.value = State.Problem("GitHub couldn't be reached. Check your connection, then try again.", loud = false)
            return
        }
        now.value = when {
            newest == null || !isNewer(newest.version, current) -> if (asked) State.Newest else State.Nothing
            !asked && settings.getString("update.skipped") == newest.version -> State.Nothing
            else -> State.Found(newest, asked)
        }
    }

    fun later() { now.value = State.Nothing }
    fun skip(release: Release) { settings.put("update.skipped", release.version); now.value = State.Nothing }

    private fun newest(): Release? {
        val list = JSONArray(open(api, "application/vnd.github+json").run { try { inputStream.bufferedReader().use { it.readText() } } finally { disconnect() } })
        return (0 until list.length()).mapNotNull { list.optJSONObject(it) }.filter { !it.optBoolean("draft") && it.optString("tag_name").startsWith(TAG) }.mapNotNull { release ->
            val assets = release.optJSONArray("assets") ?: return@mapNotNull null
            val zip = (0 until assets.length()).mapNotNull { assets.optJSONObject(it) }.firstOrNull { it.optString("name").run { startsWith("Aurea-Windows-") && endsWith(".zip") } } ?: return@mapNotNull null
            val sum = zip.optString("digest").removePrefix("sha256:")
            // Without a checksum it can't be told whether the download is whole.
            if (!zip.optString("browser_download_url").startsWith(downloads) || !sum.matches(Regex("[0-9a-f]{64}"))) return@mapNotNull null
            Release(release.optString("tag_name").removePrefix(TAG), plain(release.optString("body")), zip.optString("browser_download_url"), zip.optLong("size"), sum)
        }.maxWithOrNull { a, b -> if (isNewer(a.version, b.version)) 1 else if (isNewer(b.version, a.version)) -1 else 0 }
    }

    private fun open(address: String, accept: String) = (URI(address).toURL().openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000; readTimeout = 30_000
        setRequestProperty("Accept", accept); setRequestProperty("User-Agent", "Aurea-IPTV-Player")
        if (responseCode != 200) { disconnect(); throw IOException("HTTP $responseCode") }
    }

    /** Downloads, checks and unpacks it beside the data. Nothing of the running app is touched. */
    suspend fun download(release: Release) {
        now.value = State.Downloading(release, 0)
        log.record("UPDATE", "DOWNLOAD_STARTED", "version=${release.version}")
        val zip = File(room, "aurea.zip")
        try {
            withContext(Dispatchers.IO) {
                clean()
                check(room.mkdirs()) { "No room for the update" }
                if (folder.root.usableSpace < release.size * 7) throw NoSpace()
                val sum = MessageDigest.getInstance("SHA-256")
                val connection = open(release.address, "application/octet-stream")
                try { connection.inputStream.use { input -> zip.outputStream().use { output ->
                    val part = ByteArray(1 shl 16); var done = 0L
                    while (true) {
                        ensureActive()
                        val count = input.read(part); if (count < 0) break
                        output.write(part, 0, count); sum.update(part, 0, count); done += count
                        val percent = if (release.size > 0) (done * 100 / release.size).toInt().coerceIn(0, 100) else 0
                        if ((now.value as? State.Downloading)?.percent != percent) now.value = State.Downloading(release, percent)
                    }
                } } } finally { connection.disconnect() }
                if (sum.digest().joinToString("") { "%02x".format(it) } != release.sha256) throw IOException("The download is damaged")
                unpack(zip, fresh)
                zip.delete()
                check(File(fresh, "Aurea/Aurea.exe").isFile) { "The download has no Aurea.exe" }
            }
            log.record("UPDATE", "DOWNLOAD_FINISHED", "version=${release.version}")
            now.value = State.Ready(release)
        } catch (cancel: CancellationException) { now.value = State.Nothing; withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { clean() }; throw cancel }
        catch (error: Exception) {
            log.recordError("UPDATE", "DOWNLOAD_FAILED", error)
            withContext(Dispatchers.IO) { clean() }
            now.value = State.Problem(if (error is NoSpace) "There isn't enough free space for the update." else "The update couldn't be downloaded. Your Aurea is unchanged. Try again later.", loud = true)
        }
    }
    private class NoSpace : IOException()

    /** Starts the new version, which waits until this one has closed and then takes its place. */
    fun startInstall(): Boolean = try {
        val target = app ?: throw IOException("The folder can't be changed")
        UpdateInstall.start(File(fresh, "Aurea/Aurea.exe"), listOf("--install", target.path), File(System.getProperty("java.io.tmpdir")))
        log.record("UPDATE", "INSTALL_STARTED")
        true
    } catch (error: Exception) {
        log.recordError("UPDATE", "INSTALL_FAILED", error)
        now.value = State.Problem("The update couldn't be started. Your Aurea is unchanged.", loud = true)
        false
    }

    fun failed() { log.record("UPDATE", "INSTALL_FAILED"); now.value = State.Problem("The update couldn't be put in place, so your earlier version is back. Another program may be using Aurea's files.", loud = true) }

    /** What the last update left behind. The new version that did it may need a moment to close. */
    suspend fun tidy() = withContext(Dispatchers.IO) { repeat(10) { if (now.value !is State.Nothing || !room.exists() || clean()) return@withContext; delay(3_000) } }

    private val room get() = File(folder.root, UpdateInstall.ROOM)
    private val fresh get() = File(room, "new")
    private fun clean() = room.deleteRecursively()

    companion object {
        const val REPO = "techgorb/Aurea-IPTV-Player-Android"
        const val TAG = "windows-v"

        /** "0.14.10" > "0.14.9", as on Android; a missing part counts as 0. */
        fun isNewer(candidate: String, current: String): Boolean {
            fun parts(v: String) = v.trim().removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
            val a = parts(candidate); val b = parts(current)
            for (i in 0 until maxOf(a.size, b.size)) { val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }; if (x != y) return x > y }
            return false
        }

        private fun plain(notes: String) = notes.replace("\r", "").replace(Regex("(?m)^#+\\s*"), "").replace("**", "").replace(Regex("(?m)^- "), "• ").replace(Regex("\\n(?=[ \\w])\\s*"), " ").trim().take(3000)

        internal fun unpack(zip: File, to: File) {
            val root = to.canonicalFile
            ZipInputStream(zip.inputStream().buffered()).use { input ->
                while (true) {
                    val entry = input.nextEntry ?: break
                    val file = File(root, entry.name).canonicalFile
                    if (!file.toPath().startsWith(root.toPath())) throw IOException("The download has a file outside its folder")
                    if (entry.isDirectory) file.mkdirs() else { file.parentFile.mkdirs(); file.outputStream().use(input::copyTo) }
                }
            }
        }
    }
}

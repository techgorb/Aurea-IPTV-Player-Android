package com.techgorb.iptv.nativeapp.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.KeyStore
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.crypto.spec.PBEKeySpec

/**
 * Full encrypted application backup.
 *
 * Portable archives use PBKDF2-HMAC-SHA256 + AES-256-GCM and can be restored on
 * another Android device. Device archives use an Android Keystore AES-GCM key
 * and intentionally cannot be moved to another device. The archive is streamed
 * through ZIP; the full catalogue is never materialized as one in-memory JSON array.
 */
object FullBackupManager {
    enum class Mode { PORTABLE, DEVICE_ONLY }
    data class RestoreResult(
        val sourcesAdded: Int,
        val sourcesMatched: Int,
        val rowsMerged: Long,
        val warnings: List<String> = emptyList()
    )

    private const val MAGIC = "IPTVBK01"
    private const val VERSION = 1
    private const val PORTABLE_MODE = 1
    private const val DEVICE_MODE = 2
    private const val KDF_ITERATIONS = 310_000
    private const val MIN_PASSWORD_LENGTH = 12
    private const val MAX_LINE_BYTES = 8 * 1024 * 1024
    private const val MAX_ARCHIVE_UNCOMPRESSED = 8L * 1024L * 1024L * 1024L
    private const val DEVICE_KEY_ALIAS = "iptv_native_backup_key_v1"

    private val databaseTables = listOf(
        "media", "media_category_memberships", "vod_categories", "vod_category_totals",
        "favorites", "vod_page_progress", "vod_category_checks", "vod_raw_directory", "stalker_index_progress",
        "epg_programs", "epg_checks"
    )
    private val preferenceFiles = listOf(
        "native_tv_display", "native_tv_sources", "native_tv_epg", "native_tv_parental",
        "native_tv_playback_network", "native_tv_watch_history", "native_tv_refresh",
        "iptv_data_usage", "tv_browse_cursor", "subtitle_memory", "third_party_services",
        "native_tv_offline", "native_tv_background_playback",
        "aurea_features", "aurea_followed_series", "aurea_intro_markers_v2", "aurea_profiles"
    ) + ProfileStore.historyStoreNamesForBackup() +
        // Watch later + ✓ watched marks + per-series audio/subtitle choice (per profile).
        (listOf("native_tv_watch_history") + ProfileStore.historyStoreNamesForBackup()).flatMap {
            listOf("aurea_watch_later_$it", "aurea_watched_marks_$it")
        } + listOf("aurea_series_tracks", "aurea_channel_links")
    private val mediaFolders = listOf("recordings", "downloads", "subtitles")
    // Backups hold accounts, keys, settings and history, not downloaded videos or
    // recordings (they can be gigabytes, and the user downloads them again). Their
    // index is left out too, so a restore never lists downloads that aren't there.
    // Restore still accepts older backups that included them.
    private val exportedFolders = listOf("subtitles")
    private val exportedPreferenceFiles get() = preferenceFiles - "native_tv_offline"

    fun validatePortablePassword(password: CharArray) {
        require(password.size >= MIN_PASSWORD_LENGTH) { "Use a backup password of at least 12 characters." }
    }

    fun inspectMode(input: InputStream): Mode {
        val data = DataInputStream(BufferedInputStream(input))
        val magic = ByteArray(MAGIC.length)
        data.readFully(magic)
        require(String(magic, Charsets.US_ASCII) == MAGIC) { "This is not an IPTV Player backup." }
        val version = data.readInt()
        require(version == VERSION) { "This backup version is not supported." }
        return when (data.readUnsignedByte()) {
            PORTABLE_MODE -> Mode.PORTABLE
            DEVICE_MODE -> Mode.DEVICE_ONLY
            else -> error("Unknown backup protection mode.")
        }
    }

    fun export(
        context: Context,
        db: TvDatabase,
        output: OutputStream,
        mode: Mode,
        password: CharArray? = null,
        onProgress: (String) -> Unit = {}
    ) {
        if (mode == Mode.PORTABLE) validatePortablePassword(password ?: error("Backup password is required."))
        val random = SecureRandom()
        val salt = if (mode == Mode.PORTABLE) ByteArray(16).also(random::nextBytes) else ByteArray(0)
        val iv = ByteArray(12).also(random::nextBytes)
        val cipher = try { cipherFor(mode, Cipher.ENCRYPT_MODE, password, salt, iv) }
        finally { if (mode == Mode.PORTABLE) password?.fill('\u0000') }

        val header = DataOutputStream(output)
        header.write(MAGIC.toByteArray(Charsets.US_ASCII))
        header.writeInt(VERSION)
        header.writeByte(if (mode == Mode.PORTABLE) PORTABLE_MODE else DEVICE_MODE)
        header.writeInt(if (mode == Mode.PORTABLE) KDF_ITERATIONS else 0)
        header.writeByte(salt.size)
        header.write(salt)
        header.writeByte(iv.size)
        header.write(iv)
        header.flush()

        val encrypted = CipherOutputStream(output, cipher)
        ZipOutputStream(BufferedOutputStream(encrypted, 64 * 1024)).use { zip ->
            writeTextEntry(zip, "manifest.json", JSONObject().apply {
                put("format", "iptv-player-full-backup")
                put("version", VERSION)
                put("createdAt", System.currentTimeMillis())
                put("protection", mode.name)
                put("catalogueTables", JSONArray(databaseTables))
                put("preferences", JSONArray(exportedPreferenceFiles))
                put("sourceCredentials", "included-inside-encrypted-payload")
                put("files", JSONArray(exportedFolders))
            }.toString())

            val snapshot = db.readableDatabase
            snapshot.beginTransactionNonExclusive()
            try {
                onProgress("Saving source accounts securely…")
                writeSources(zip, snapshot)

                databaseTables.forEachIndexed { index, table ->
                    onProgress("Backing up catalogue ${index + 1}/${databaseTables.size}: $table…")
                    writeTable(zip, snapshot, table)
                }
                snapshot.setTransactionSuccessful()
            } finally {
                snapshot.endTransaction()
            }

            onProgress("Saving settings, favourites and viewing history…")
            writePreferences(zip, context)

            onProgress("Saving local recordings and downloads, where present…")
            writePrivateMediaFiles(zip, context)
            writeTextEntry(zip, "complete.marker", "IPTV Player backup complete\n")
        }
    }

    fun restore(
        context: Context,
        db: TvDatabase,
        input: InputStream,
        password: CharArray? = null,
        onProgress: (String) -> Unit = {}
    ): RestoreResult {
        val raw = DataInputStream(BufferedInputStream(input))
        val magic = ByteArray(MAGIC.length)
        raw.readFully(magic)
        require(String(magic, Charsets.US_ASCII) == MAGIC) { "This is not an IPTV Player backup." }
        require(raw.readInt() == VERSION) { "This backup version is not supported." }
        val modeByte = raw.readUnsignedByte()
        val iterations = raw.readInt()
        val salt = ByteArray(raw.readUnsignedByte()).also(raw::readFully)
        val iv = ByteArray(raw.readUnsignedByte()).also(raw::readFully)
        val mode = when (modeByte) {
            PORTABLE_MODE -> Mode.PORTABLE
            DEVICE_MODE -> Mode.DEVICE_ONLY
            else -> error("Unknown backup protection mode.")
        }
        if (mode == Mode.PORTABLE) validatePortablePassword(password ?: error("This backup requires its password."))
        if (mode == Mode.PORTABLE) require(iterations in 200_000..1_000_000) { "Unsupported backup password settings." }
        require(iv.size == 12 && (mode == Mode.DEVICE_ONLY || salt.size == 16)) { "Backup header is damaged." }

        val cipher = try { cipherFor(mode, Cipher.DECRYPT_MODE, password, salt, iv, iterations) }
        finally { if (mode == Mode.PORTABLE) password?.fill('\u0000') }
        val cipherInput = CipherInputStream(raw, cipher)
        val zip = ZipInputStream(BufferedInputStream(NonClosingInputStream(cipherInput), 64 * 1024))
        val idMap = LinkedHashMap<Long, Long>()
        val knownSources = db.sources().toMutableList()
        var added = 0
        var matched = 0
        var mergedRows = 0L
        var manifestSeen = false
        var completeSeen = false
        var stagedPreferences: JSONObject? = null
        var totalUncompressed = 0L
        val seenEntries = HashSet<String>()
        val stagingRoot = java.io.File(context.cacheDir, "iptv-backup-restore-${System.currentTimeMillis()}-${SecureRandom().nextInt(1_000_000)}")
        val stagedMediaFiles = ArrayList<Pair<java.io.File, java.io.File>>()

        val sql = db.writableDatabase
        var transactionStarted = false
        try {
            sql.beginTransaction()
            transactionStarted = true
            var entry = zip.nextEntry
            while (entry != null) {
                require(!entry.isDirectory) { "Unexpected directory entry in backup." }
                require(entry.name.length <= 240 && !entry.name.startsWith("/") && !entry.name.contains("..")) { "Unsafe backup entry." }
                require(seenEntries.add(entry.name)) { "Backup contains a duplicate entry." }
                require(seenEntries.size <= 100_000) { "Backup contains too many entries." }
                val entryInput = EntryCountingInputStream(zip) { count ->
                    totalUncompressed += count
                    require(totalUncompressed <= MAX_ARCHIVE_UNCOMPRESSED) { "Backup expands beyond the permitted size." }
                }
                when {
                    entry.name == "manifest.json" -> {
                        val manifest = JSONObject(readEntryText(entryInput, MAX_LINE_BYTES))
                        require(manifest.optString("format") == "iptv-player-full-backup" && manifest.optInt("version") == VERSION) {
                            "Backup manifest is invalid or unsupported."
                        }
                        val declaredTables = manifest.optJSONArray("catalogueTables") ?: JSONArray()
                        require(databaseTables.all { table -> (0 until declaredTables.length()).any { declaredTables.optString(it) == table } }) {
                            "Backup catalogue manifest is incomplete."
                        }
                        manifestSeen = true
                    }
                    entry.name == "sources.jsonl" -> {
                        require(manifestSeen) { "Backup manifest must be first." }
                        onProgress("Restoring source accounts…")
                        val bufferedLines = BufferedInputStream(entryInput, 64 * 1024)
                        while (true) {
                            val value = readBoundedUtf8Line(bufferedLines, MAX_LINE_BYTES) ?: break
                            val sourceJson = JSONObject(value)
                            val oldId = sourceJson.getLong("id")
                            val type = SourceType.valueOf(sourceJson.getString("type"))
                            val server = sourceJson.optString("server", "")
                            val username = sourceJson.optString("username", "")
                            val mac = sourceJson.optString("mac", "")
                            val existing = knownSources.firstOrNull {
                                it.type == type && it.server == server && it.username == username && it.mac == mac
                            }
                            val newId = if (existing != null) {
                                matched++
                                existing.id
                            } else {
                                added++
                                val imported = Source(
                                    name = sourceJson.optString("name", "Imported source"),
                                    type = type,
                                    server = server,
                                    username = username,
                                    password = sourceJson.optString("password", ""),
                                    mac = mac,
                                    m3uMode = sourceJson.optString("m3u_mode", "auto"),
                                    followRedirects = sourceJson.optInt("follow_redirects", 1) != 0,
                                    allowInsecureHttp = sourceJson.optInt("allow_insecure_http", 0) != 0
                                )
                                db.saveSource(imported).also { newId -> knownSources += imported.copy(id = newId) }
                            }
                            idMap[oldId] = newId
                        }
                    }
                    entry.name.startsWith("db/") && entry.name.endsWith(".jsonl") -> {
                        require(manifestSeen) { "Backup manifest is missing." }
                        val table = entry.name.removePrefix("db/").removeSuffix(".jsonl")
                        require(table in databaseTables) { "Unknown database table in backup." }
                        onProgress("Merging ${table.replace('_', ' ')}…")
                        val columns = tableColumns(sql, table)
                        val bufferedLines = BufferedInputStream(entryInput, 64 * 1024)
                        var batch = 0
                        while (true) {
                            val text = readBoundedUtf8Line(bufferedLines, MAX_LINE_BYTES) ?: break
                            val row = JSONObject(text)
                            val oldSourceId = row.optLong("source_id", -1L)
                            if ("source_id" in columns) {
                                val mapped = idMap[oldSourceId] ?: continue // Never attach rows to an unrelated local source.
                                row.put("source_id", mapped)
                            }
                            val values = toContentValues(row, columns)
                            when (table) {
                                "vod_page_progress" -> mergeProgress(sql, values)
                                "stalker_index_progress" -> mergeStalkerIndexProgress(sql, values)
                                "epg_checks" -> mergeEpgCheck(sql, values)
                                else -> sql.insertWithOnConflict(table, null, values, SQLiteDatabase.CONFLICT_IGNORE)
                            }
                            mergedRows++
                            batch++
                            if (batch % 500 == 0) onProgress("Merging ${table.replace('_', ' ')} · ${batch} rows in this section…")
                        }
                    }
                    entry.name == "preferences.json" -> {
                        stagedPreferences = JSONObject(readEntryText(entryInput, 2 * 1024 * 1024))
                    }
                    entry.name.startsWith("files/") -> {
                        // Stage files until the whole AES-GCM archive authenticates. A bad
                        // password or damaged archive must not leave partially restored media.
                        stagedMediaFiles += restorePrivateMediaFile(context, entry.name.removePrefix("files/"), entryInput, stagingRoot)
                    }
                    entry.name == "complete.marker" -> {
                        completeSeen = readEntryText(entryInput, 1024).contains("backup complete")
                    }
                    else -> error("Unexpected backup entry: ${entry.name}")
                }
                // Drain current entry and account for archive expansion before moving on.
                val drain = ByteArray(32 * 1024)
                while (true) {
                    val n = entryInput.read(drain)
                    if (n < 0) break
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
            require(manifestSeen && completeSeen && "sources.jsonl" in seenEntries && "preferences.json" in seenEntries &&
                databaseTables.all { "db/$it.jsonl" in seenEntries }) {
                "Backup is incomplete; nothing has been restored."
            }
            zip.close()
            // The ZIP end marker is not the cryptographic boundary. Drain the
            // non-closing CipherInputStream to force AES-GCM authentication/tag checks.
            val verifyBuffer = ByteArray(32 * 1024)
            while (cipherInput.read(verifyBuffer) >= 0) { /* authenticate complete ciphertext */ }
            sql.setTransactionSuccessful()
        } catch (failure: Throwable) {
            runCatching { stagingRoot.deleteRecursively() }
            throw failure
        } finally {
            // A single endTransaction commits only after setTransactionSuccessful;
            // otherwise SQLite rolls back the entire database merge.
            if (transactionStarted) runCatching { sql.endTransaction() }
            runCatching { zip.close() }
            runCatching { cipherInput.close() }
        }

        // Finish media restoration only after authentication and DB commit. Existing
        // files are never overwritten during merge; conflicting names receive a suffix.
        val postCommitWarnings = ArrayList<String>()
        try {
            stagedMediaFiles.forEach { (staged, intended) ->
                runCatching {
                    intended.parentFile?.mkdirs()
                    var target = intended
                    if (target.exists()) {
                        if (target.length() == staged.length() && sha256File(target).contentEquals(sha256File(staged))) {
                            staged.delete()
                            return@forEach
                        }
                        target = java.io.File(intended.parentFile, intended.nameWithoutExtension +
                            ".restored-${System.currentTimeMillis()}" +
                            if (intended.extension.isBlank()) "" else ".${intended.extension}")
                    }
                    if (!staged.renameTo(target)) staged.inputStream().use { input -> target.outputStream().use { out -> input.copyTo(out, 64 * 1024) } }
                    staged.delete()
                }.onFailure { postCommitWarnings += "A media file could not be restored." }
            }
        } finally { stagingRoot.deleteRecursively() }

        // Preferences are applied only after the encrypted archive and DB transaction
        // are verified. Existing local values win, implementing non-destructive merge.
        runCatching { stagedPreferences?.let { mergePreferences(context, it, idMap) } }
            .onFailure { postCommitWarnings += "Some preferences could not be merged." }
        runCatching { rescheduleSourceRefreshes(context, idMap) }
            .onFailure { postCommitWarnings += "Some scheduled source refreshes could not be restored." }
        return RestoreResult(added, matched, mergedRows, postCommitWarnings.distinct())
    }

    private fun cipherFor(
        mode: Mode, operation: Int, password: CharArray?, salt: ByteArray, iv: ByteArray,
        iterations: Int = KDF_ITERATIONS
    ): Cipher {
        val key: SecretKey = if (mode == Mode.PORTABLE) {
            val encoded = PortableBackupCrypto.deriveAes256(password ?: error("Backup password is required."), salt, iterations)
            SecretKeySpec(encoded, "AES").also { encoded.fill(0) }
        } else deviceKey()
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(operation, key, GCMParameterSpec(128, iv))
        }
    }

    private fun deviceKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(DEVICE_KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(
            DEVICE_KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build())
        return generator.generateKey()
    }

    private fun writeSources(zip: ZipOutputStream, snapshot: SQLiteDatabase) {
        zip.putNextEntry(ZipEntry("sources.jsonl"))
        val cursor = snapshot.rawQuery(
            "SELECT id,name,type,server,username,password,mac,m3u_mode,follow_redirects,allow_insecure_http FROM sources ORDER BY id", null
        )
        cursor.use { c ->
            while (c.moveToNext()) {
                val type = SourceType.valueOf(c.getString(2))
                val rawServer = c.getString(3).orEmpty()
                val rawPassword = c.getString(5).orEmpty()
                val server = if (type == SourceType.M3U && rawServer.startsWith("vault:")) CredentialVault.decrypt(rawServer) else rawServer
                val password = if (rawPassword.startsWith("vault:")) CredentialVault.decrypt(rawPassword) else rawPassword
                val row = JSONObject().put("id", c.getLong(0)).put("name", c.getString(1))
                    .put("type", type.name).put("server", server).put("username", c.getString(4) ?: "")
                    .put("password", password).put("mac", c.getString(6) ?: "")
                    .put("m3u_mode", c.getString(7) ?: "auto").put("follow_redirects", c.getInt(8))
                    .put("allow_insecure_http", c.getInt(9))
                zip.write(row.toString().toByteArray(Charsets.UTF_8)); zip.write('\n'.code)
            }
        }
        zip.closeEntry()
    }

    private fun writeTable(zip: ZipOutputStream, sql: SQLiteDatabase, table: String) {
        require(table in databaseTables)
        zip.putNextEntry(ZipEntry("db/$table.jsonl"))
        sql.rawQuery("SELECT * FROM $table", null).use { cursor ->
            while (cursor.moveToNext()) {
                val row = cursorToJson(cursor)
                zip.write(row.toString().toByteArray(Charsets.UTF_8)); zip.write('\n'.code)
            }
        }
        zip.closeEntry()
    }

    private fun cursorToJson(cursor: Cursor): JSONObject = JSONObject().apply {
        for (index in 0 until cursor.columnCount) {
            val name = cursor.getColumnName(index)
            when (cursor.getType(index)) {
                Cursor.FIELD_TYPE_NULL -> put(name, JSONObject.NULL)
                Cursor.FIELD_TYPE_INTEGER -> put(name, cursor.getLong(index))
                Cursor.FIELD_TYPE_FLOAT -> put(name, cursor.getDouble(index))
                Cursor.FIELD_TYPE_BLOB -> put(name, Base64.encodeToString(cursor.getBlob(index), Base64.NO_WRAP))
                else -> put(name, cursor.getString(index))
            }
        }
    }

    private fun writePreferences(zip: ZipOutputStream, context: Context) {
        val preferenceFiles = exportedPreferenceFiles
        val root = JSONObject()
        preferenceFiles.forEach { name ->
            val values = JSONObject()
            context.getSharedPreferences(name, Context.MODE_PRIVATE).all.forEach { (key, value) ->
                val encoded = if (name == "third_party_services" && key in setOf("opensubtitles_api_key", "tmdb_api_key", "gemini_api_key") && value is String) {
                    // Keystore ciphertext is device-bound. Put the plaintext only inside
                    // the already password/device-encrypted archive and re-encrypt on restore.
                    val portableSecret = if (value.isBlank()) "" else CredentialVault.decrypt(value)
                    JSONObject().put("type", "portable_secret").put("value", portableSecret)
                } else when (value) {
                    is Boolean -> JSONObject().put("type", "boolean").put("value", value)
                    is Int -> JSONObject().put("type", "int").put("value", value)
                    is Long -> JSONObject().put("type", "long").put("value", value)
                    is Float -> JSONObject().put("type", "float").put("value", value.toDouble())
                    is String -> JSONObject().put("type", "string").put("value", value)
                    is Set<*> -> JSONObject().put("type", "set").put("value", JSONArray(value.filterIsInstance<String>().sorted()))
                    else -> null
                }
                if (encoded != null) values.put(key, encoded)
            }
            root.put(name, values)
        }
        writeTextEntry(zip, "preferences.json", root.toString())
    }

    private fun writePrivateMediaFiles(zip: ZipOutputStream, context: Context) {
        exportedFolders.forEach { folder ->
            val base = mediaFolderBase(context, folder)
            if (!base.exists()) return@forEach
            base.walkTopDown().filter { it.isFile }.forEach { file ->
                val canonicalBase = base.canonicalFile.toPath()
                val canonicalFile = file.canonicalFile.toPath()
                require(canonicalFile.startsWith(canonicalBase)) { "A media file escaped its backup folder." }
                val relative = base.toPath().relativize(canonicalFile).toString().replace('\\', '/')
                zip.putNextEntry(ZipEntry("files/$folder/$relative"))
                file.inputStream().use { source -> source.copyTo(zip, 64 * 1024) }
                zip.closeEntry()
            }
        }
    }

    private fun mediaFolderBase(context: Context, folder: String): java.io.File {
        require(folder in mediaFolders) { "Unsupported backup media folder." }
        val root = if (folder == "subtitles") context.filesDir else (context.getExternalFilesDir(null) ?: context.filesDir)
        return java.io.File(root, folder)
    }

    private fun restorePrivateMediaFile(
        context: Context, relative: String, source: InputStream, stagingRoot: java.io.File
    ): Pair<java.io.File, java.io.File> {
        val pieces = relative.split('/').filter { it.isNotBlank() }
        require(pieces.size >= 2 && pieces.first() in mediaFolders && pieces.none { it == "." || it == ".." }) {
            "Backup contains an unsafe media path."
        }
        val base = mediaFolderBase(context, pieces.first()).canonicalFile
        var intended = base
        pieces.drop(1).forEach { intended = java.io.File(intended, it) }
        val canonical = intended.canonicalFile
        require(canonical.toPath().startsWith(base.toPath())) { "Backup media path is outside app storage." }
        val stagingBase = java.io.File(stagingRoot, pieces.first()).canonicalFile
        var staged = stagingBase
        pieces.drop(1).forEach { staged = java.io.File(staged, it) }
        val stagedCanonical = staged.canonicalFile
        require(stagedCanonical.toPath().startsWith(stagingBase.toPath())) { "Backup staging path is unsafe." }
        stagedCanonical.parentFile?.mkdirs()
        stagedCanonical.outputStream().buffered().use { out ->
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val count = source.read(buffer)
                if (count < 0) break
                total += count
                require(total <= MAX_ARCHIVE_UNCOMPRESSED) { "A backup media file is too large." }
                out.write(buffer, 0, count)
            }
        }
        return stagedCanonical to canonical
    }

    private fun tableColumns(sql: SQLiteDatabase, table: String): Set<String> =
        sql.rawQuery("PRAGMA table_info($table)", null).use { c ->
            buildSet { while (c.moveToNext()) add(c.getString(1)) }
        }

    private fun toContentValues(row: JSONObject, allowedColumns: Set<String>): ContentValues {
        val values = ContentValues()
        val keys = row.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key !in allowedColumns) continue
            when (val value = row.get(key)) {
                JSONObject.NULL -> values.putNull(key)
                is Boolean -> values.put(key, if (value) 1 else 0)
                is Int -> values.put(key, value)
                is Long -> values.put(key, value)
                is Double -> values.put(key, value)
                is Number -> values.put(key, value.toLong())
                is String -> values.put(key, value)
                else -> error("Unsupported value in backup row.")
            }
        }
        return values
    }

    private fun mergeProgress(sql: SQLiteDatabase, values: ContentValues) {
        val sourceId = values.getAsLong("source_id") ?: return
        val kind = values.getAsString("kind") ?: return
        val category = values.getAsString("category_id") ?: return
        val page = values.getAsInteger("last_page") ?: 0
        val finished = values.getAsInteger("finished") ?: 0
        sql.execSQL(
            "UPDATE vod_page_progress SET last_page=MAX(last_page,?),finished=MAX(finished,?) WHERE source_id=? AND kind=? AND category_id=?",
            arrayOf(page, finished, sourceId, kind, category)
        )
        // Update first, then insert only when the source device has no row.
        // This avoids newer SQLite UPSERT syntax on Android 10.
        sql.execSQL(
            "INSERT OR IGNORE INTO vod_page_progress(source_id,kind,category_id,last_page,finished) VALUES(?,?,?,?,?)",
            arrayOf(sourceId, kind, category, page, finished)
        )
    }

    private fun mergeStalkerIndexProgress(sql: SQLiteDatabase, values: ContentValues) {
        val sourceId=values.getAsLong("source_id") ?: return
        val route=values.getAsString("route_id") ?: return
        val page=values.getAsInteger("last_page") ?: 0
        val signature=values.getAsString("last_signature").orEmpty()
        val repeats=values.getAsInteger("repeat_count") ?: 0
        val finished=values.getAsInteger("finished") ?: 0
        val pageSize=values.getAsInteger("page_size") ?: 0
        sql.execSQL("UPDATE stalker_index_progress SET last_page=MAX(last_page,?),last_signature=CASE WHEN ?>=last_page THEN ? ELSE last_signature END,repeat_count=CASE WHEN ?>=last_page THEN ? ELSE repeat_count END,finished=MAX(finished,?),page_size=CASE WHEN ?>0 THEN ? ELSE page_size END WHERE source_id=? AND route_id=?",
            arrayOf(page,page,signature,page,repeats,finished,pageSize,pageSize,sourceId,route))
        sql.execSQL("INSERT OR IGNORE INTO stalker_index_progress(source_id,route_id,last_page,last_signature,repeat_count,finished,page_size) VALUES(?,?,?,?,?,?,?)",
            arrayOf(sourceId,route,page,signature,repeats,finished,pageSize))
    }

    private fun mergeEpgCheck(sql: SQLiteDatabase, values: ContentValues) {
        val sourceId = values.getAsLong("source_id") ?: return
        val channel = values.getAsString("channel_id") ?: return
        val checked = values.getAsLong("checked_ms") ?: 0L
        sql.execSQL(
            "UPDATE epg_checks SET checked_ms=MAX(checked_ms,?) WHERE source_id=? AND channel_id=?",
            arrayOf(checked, sourceId, channel)
        )
        sql.execSQL(
            "INSERT OR IGNORE INTO epg_checks(source_id,channel_id,checked_ms) VALUES(?,?,?)",
            arrayOf(sourceId, channel, checked)
        )
    }

    private fun mergePreferences(context: Context, root: JSONObject, idMap: Map<Long, Long>) {
        preferenceFiles.forEach { name ->
            val input = root.optJSONObject(name) ?: return@forEach
            val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
            val editor = prefs.edit()
            val keys = input.keys()
            while (keys.hasNext()) {
                val oldKey = keys.next()
                val key = remapPreferenceKey(name, oldKey, idMap) ?: continue
                if (name == "native_tv_sources" && oldKey == "active_source_id") {
                    val oldId = input.optJSONObject(oldKey)?.optLong("value", -1L) ?: -1L
                    if (oldId !in idMap) continue
                }
                val encoded = input.optJSONObject(oldKey) ?: continue
                val value = encoded.opt("value")

                // These two records are collections: merge them rather than preserving
                // one whole JSON/string set and accidentally discarding the other device.
                if (name == "native_tv_watch_history" && oldKey == "entries" && value is String) {
                    val remapped = remapPreferenceValue(name, oldKey, value, idMap)
                    editor.putString(key, mergeWatchHistory(prefs.getString(key, "[]").orEmpty(), remapped))
                    continue
                }
                if (name == "native_tv_sources" && oldKey == "browser_selected_ids" && value is String) {
                    val remapped = remapPreferenceValue(name, oldKey, value, idMap)
                    val current = prefs.getString(key, "").orEmpty().split(',').mapNotNull { it.toLongOrNull() }
                    val incoming = remapped.split(',').mapNotNull { it.toLongOrNull() }
                    editor.putString(key, (current + incoming).distinct().sorted().joinToString(","))
                    continue
                }
                if (name == "native_tv_parental" && oldKey.startsWith("locked_") && value is JSONArray) {
                    val incoming = (0 until value.length()).mapNotNull { i ->
                        remapLockedCategory(value.optString(i), idMap)
                    }.toSet()
                    val current = prefs.getStringSet(key, emptySet()).orEmpty()
                    editor.putStringSet(key, current + incoming)
                    continue
                }
                if (prefs.contains(key)) continue // preserve current scalar values
                when (encoded.optString("type")) {
                    "portable_secret" -> if (name == "third_party_services" && oldKey in setOf("opensubtitles_api_key", "tmdb_api_key", "gemini_api_key") && value is String) {
                        editor.putString(key, if (value.isBlank()) "" else CredentialVault.encrypt(value))
                    }
                    "boolean" -> if (value is Boolean) editor.putBoolean(key, value)
                    "int" -> if (value is Number) editor.putInt(key, value.toInt())
                    "long" -> if (value is Number) {
                        val mapped = if (name == "native_tv_sources" && oldKey == "active_source_id")
                            idMap[value.toLong()] ?: value.toLong() else value.toLong()
                        editor.putLong(key, mapped)
                    }
                    "float" -> if (value is Number) editor.putFloat(key, value.toFloat())
                    "string" -> if (value is String) {
                        val mappedValue = if (name == "subtitle_memory" && oldKey.endsWith("_file"))
                            java.io.File(java.io.File(context.filesDir, "subtitles"), java.io.File(value).name).absolutePath
                        else remapPreferenceValue(name, oldKey, value, idMap)
                        editor.putString(key, mappedValue)
                    }
                    "set" -> if (value is JSONArray) {
                        val incoming = (0 until value.length()).mapNotNull { i -> value.optString(i).takeIf { it.isNotBlank() } }
                        val remapped = if (name == "native_tv_parental" && oldKey.startsWith("locked_"))
                            incoming.mapNotNull { remapLockedCategory(it, idMap) }.toSet()
                        else incoming.toSet()
                        val combined = if (name == "native_tv_parental" && oldKey.startsWith("locked_"))
                            (prefs.getStringSet(key, emptySet()).orEmpty() + remapped)
                        else remapped
                        editor.putStringSet(key, combined)
                    }
                }
            }
            editor.apply()
        }
    }

    private fun mergeWatchHistory(existing: String, imported: String): String {
        val merged = LinkedHashMap<String, JSONObject>()
        fun absorb(raw: String) {
            val array = runCatching { JSONArray(raw) }.getOrNull() ?: return
            for (index in 0 until array.length()) {
                val row = array.optJSONObject(index) ?: continue
                val key = "${row.optLong("sourceId")}:${row.optString("kind")}:${row.optString("id")}"
                val prior = merged[key]
                if (prior == null || row.optLong("watchedAt") >= prior.optLong("watchedAt")) merged[key] = row
            }
        }
        absorb(existing)
        absorb(imported)
        val result = JSONArray()
        merged.values.sortedByDescending { it.optLong("watchedAt") }.take(80).forEach(result::put)
        return result.toString()
    }

    private fun remapPreferenceKey(name: String, oldKey: String, idMap: Map<Long, Long>): String? {
        if (name == "subtitle_memory") {
            val oldId = oldKey.substringBefore('_').toLongOrNull() ?: return null
            val newId = idMap[oldId] ?: return null
            return newId.toString() + oldKey.removePrefix(oldId.toString())
        }
        if (name == "iptv_data_usage") {
            val pieces = oldKey.split('.')
            if (pieces.size >= 6 && pieces.take(3) == listOf("iptv", "usage", "v1") &&
                pieces[3] in listOf("limit", "alerts", "used", "warned")) {
                val oldId = pieces[4].toLongOrNull() ?: return null
                val newId = idMap[oldId] ?: return null
                return pieces.toMutableList().apply { this[4] = newId.toString() }.joinToString(".")
            }
        }
        if (name == "tv_browse_cursor" && (oldKey.startsWith("category:") || oldKey.startsWith("position:"))) {
            val prefix = oldKey.substringBefore(':')
            val section = oldKey.substringAfter(':')
            val sourcePart = section.substringBefore(':')
            val suffix = section.substringAfter(':', "")
            val mappedIds = sourcePart.split(',').mapNotNull { it.toLongOrNull()?.let(idMap::get) }
            if (mappedIds.isEmpty()) return null
            return "$prefix:${mappedIds.distinct().joinToString(",")}:$suffix"
        }
        val prefixes = when (name) {
            "native_tv_sources" -> listOf("enabled_source_")
            "native_tv_epg" -> listOf("xmltv_")
            "native_tv_parental" -> listOf("locked_")
            "native_tv_refresh" -> listOf("hours_")
            "native_tv_playback_network" -> listOf("allow_cross_protocol_", "user_agent_")
            else -> emptyList()
        }
        val prefix = prefixes.firstOrNull { oldKey.startsWith(it) }
        if (prefix != null) {
            val oldId = oldKey.removePrefix(prefix).toLongOrNull() ?: return null
            return idMap[oldId]?.let { "$prefix$it" }
        }
        return oldKey
    }

    private fun remapPreferenceValue(name: String, key: String, value: String, idMap: Map<Long, Long>): String {
        if (name == "native_tv_sources" && key == "browser_selected_ids") {
            return value.split(',').mapNotNull { it.toLongOrNull()?.let(idMap::get) }.distinct().joinToString(",")
        }
        if (name == "native_tv_watch_history" && key == "entries") {
            val history = runCatching { JSONArray(value) }.getOrNull() ?: return "[]"
            val mapped = JSONArray()
            for (index in 0 until history.length()) {
                val item = history.optJSONObject(index) ?: continue
                val newId = idMap[item.optLong("sourceId", -1L)] ?: continue
                item.put("sourceId", newId)
                mapped.put(item)
            }
            return mapped.toString()
        }
        return value
    }

    private fun remapLockedCategory(value: String, idMap: Map<Long, Long>): String? {
        val parts = value.split(':', limit = 3)
        if (parts.size != 3) return null
        val oldId = parts[0].toLongOrNull() ?: return null
        val newId = idMap[oldId] ?: return null
        return "$newId:${parts[1]}:${parts[2]}"
    }

    private fun rescheduleSourceRefreshes(context: Context, idMap: Map<Long, Long>) {
        val stored = context.getSharedPreferences("native_tv_refresh", Context.MODE_PRIVATE)
        idMap.values.distinct().forEach { id ->
            val hours = stored.getInt("hours_$id", 0)
            if (hours in listOf(6, 12, 24)) SourceRefreshWorker.schedule(context, id, hours)
        }
    }

    private fun sha256File(file: java.io.File): ByteArray {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest()
    }

    private fun writeTextEntry(zip: ZipOutputStream, name: String, text: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(text.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    /** Read a UTF-8 JSONL record without allowing readLine() to allocate an unbounded string. */
    private fun readBoundedUtf8Line(input: InputStream, maxBytes: Int): String? {
        val output = java.io.ByteArrayOutputStream(minOf(maxBytes, 16 * 1024))
        var sawAny = false
        while (true) {
            val value = input.read()
            if (value < 0) {
                if (!sawAny) return null
                break
            }
            if (value == '\n'.code) break
            require(output.size() < maxBytes) { "Backup record exceeds the permitted size." }
            output.write(value)
            sawAny = true
        }
        val bytes = output.toByteArray()
        val length = if (bytes.isNotEmpty() && bytes.last() == '\r'.code.toByte()) bytes.size - 1 else bytes.size
        return String(bytes, 0, length, Charsets.UTF_8)
    }

    private fun readEntryText(input: InputStream, maxBytes: Int): String {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= maxBytes) { "Backup metadata is too large." }
            output.write(buffer, 0, count)
        }
        return output.toString(Charsets.UTF_8.name())
    }

    private class EntryCountingInputStream(
        input: InputStream,
        private val onBytes: (Long) -> Unit
    ) : FilterInputStream(input) {
        override fun read(): Int {
            val value = super.read()
            if (value >= 0) onBytes(1L)
            return value
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val count = super.read(buffer, offset, length)
            if (count > 0) onBytes(count.toLong())
            return count
        }
        override fun close() { /* The owning ZipInputStream controls the entry lifetime. */ }
    }

    private class NonClosingInputStream(input: InputStream) : FilterInputStream(input) {
        override fun close() { /* CipherInputStream is drained and closed by its owner. */ }
    }
}

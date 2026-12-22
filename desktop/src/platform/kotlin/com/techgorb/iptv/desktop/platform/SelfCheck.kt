package com.techgorb.iptv.desktop.platform

import com.techgorb.iptv.desktop.data.Library
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.SecretStore
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import com.techgorb.iptv.nativeapp.provider.Network
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.AclEntry
import java.nio.file.attribute.AclEntryPermission
import java.nio.file.attribute.AclEntryType
import java.nio.file.attribute.AclFileAttributeView

/**
 * `Aurea.exe --self-check result.txt`: tries the parts that can be missing from a packaged app
 * (encryption, database, secure connections) in a temporary folder, for the build's own test.
 */
object SelfCheck {
    fun run(result: File, more: List<Pair<String, () -> String>> = emptyList()): Boolean {
        val folder = Files.createTempDirectory("aurea-check").toFile()
        val lines = listOf<Pair<String, () -> Unit>>(
            "encryption" to {
                val hidden = WindowsSecretStore.encrypt("Example wörd")
                check("Example" !in hidden && WindowsSecretStore.decrypt(hidden) == "Example wörd")
            },
            "library" to { FileSettings(File(folder, "settings.json")).use { settings ->
                Library(File(folder, "library.db"), WindowsSecretStore, settings).use { it.save(Source(0, "Test", SourceType.XTREAM, "http://a.example", "user", "pass")) }
                Library(File(folder, "library.db"), WindowsSecretStore, settings).use {
                    check(it.sources().single().password == "pass" && it.count(1, Kind.LIVE) == 0)
                }
            } },
            "logins that move with the folder" to { if (System.getProperty("os.name").startsWith("Windows")) FileSettings(File(folder, "move.json")).use { settings ->
                val file = File(folder, "move.db"); val key = File(folder, "logins.key")
                Library(file, WindowsSecretStore, settings).use { it.save(Source(0, "Test", SourceType.XTREAM, "http://a.example", "user", "pass")) }
                val secrets = FolderSecretStore(key, WindowsSecretStore)
                Library(file, secrets, settings).use { check(it.moveSecrets(settings, secrets::isMine) > 0) }
                // Another PC can't use Windows' own key.
                val elsewhere = object : SecretStore { override fun encrypt(plain: String) = error("not here"); override fun decrypt(stored: String) = error("not here") }
                Library(file, FolderSecretStore(key, elsewhere), settings).use { check(it.sources().single().run { password == "pass" && !credentialRecoveryNeeded }) }
            } },
            "library Windows won't write" to { if (System.getProperty("os.name").startsWith("Windows")) FileSettings(File(folder, "settings.json")).use { settings ->
                val data = DataFolder(File(folder, "locked"), true)
                fun open() = LibraryFile(data).use { Library(data.database, WindowsSecretStore, settings) }
                open().use { it.save(Source(0, "Test", SourceType.XTREAM, "http://a.example", "user", "pass")) }
                data.database.setReadOnly()
                open().use { check(it.sources().single().password == "pass") { "read-only mark" } }
                // Without the right to change the file, as when another account made it.
                val rights = Files.getFileAttributeView(data.database.toPath(), AclFileAttributeView::class.java)
                rights.acl = listOf(AclEntry.newBuilder().setType(AclEntryType.DENY).setPrincipal(rights.owner).setPermissions(AclEntryPermission.WRITE_DATA, AclEntryPermission.APPEND_DATA).build()) + rights.acl
                check(!LibraryFile.canWrite(data.database)) { "the rights were not taken away" }
                check(runCatching { Library(data.database, WindowsSecretStore, settings).close() }.isFailure) { "it opened without rights" }
                open().use { it.save(Source(0, "Second", SourceType.XTREAM, "http://b.example", "user", "pass")); check(it.sources().size == 2) { "no rights" } }
            } },
            "secure connection" to { runBlocking { check(Network.text("https://api.github.com/zen").isNotBlank()) } },
        ).map { (name, test) -> name to runCatching { test(); "ok" } } + more.map { (name, test) -> name to runCatching(test) }
        folder.deleteRecursively()
        result.writeText(lines.joinToString("\n", postfix = "\n") { (name, r) -> "$name: ${r.getOrElse { it.toString() }}" })
        return lines.all { it.second.isSuccess }
    }
}

package com.techgorb.iptv.desktop.platform

import com.techgorb.iptv.desktop.data.Library
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import com.techgorb.iptv.nativeapp.provider.Network
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files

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
            "secure connection" to { runBlocking { check(Network.text("https://api.github.com/zen").isNotBlank()) } },
        ).map { (name, test) -> name to runCatching { test(); "ok" } } + more.map { (name, test) -> name to runCatching(test) }
        folder.deleteRecursively()
        result.writeText(lines.joinToString("\n", postfix = "\n") { (name, r) -> "$name: ${r.getOrElse { it.toString() }}" })
        return lines.all { it.second.isSuccess }
    }
}

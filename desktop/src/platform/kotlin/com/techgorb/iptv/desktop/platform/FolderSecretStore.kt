package com.techgorb.iptv.desktop.platform

import com.techgorb.iptv.nativeapp.data.SecretStore
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypts with a key that is kept in the data folder, so a copied Aurea folder works on another PC without entering
 * anything. Logins are not readable in the files or in a copied library, but whoever has the whole folder can use them.
 * Text from before is still read with [earlier].
 */
class FolderSecretStore(private val file: File, private val earlier: SecretStore) : SecretStore {
    private val random = SecureRandom()
    private val key by lazy {
        val saved = if (file.isFile) Base64.getDecoder().decode(file.readText().trim()).also { check(it.size == 32) { "The key file is damaged" } } else null
        SecretKeySpec(saved ?: ByteArray(32).also {
            random.nextBytes(it)
            // Written whole or not at all, before anything is encrypted with it.
            val part = File(file.path + ".new").apply { writeText(Base64.getEncoder().encodeToString(it)) }
            Files.move(part.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }, "AES")
    }

    override fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        val nonce = ByteArray(12).also(random::nextBytes)
        return PREFIX + Base64.getEncoder().encodeToString(nonce + cipher(Cipher.ENCRYPT_MODE, nonce).doFinal(plain.toByteArray()))
    }

    override fun decrypt(stored: String): String {
        if (stored.isEmpty()) return ""
        if (!isMine(stored)) return earlier.decrypt(stored)
        val bytes = Base64.getDecoder().decode(stored.removePrefix(PREFIX))
        return String(cipher(Cipher.DECRYPT_MODE, bytes.copyOf(12)).doFinal(bytes, 12, bytes.size - 12))
    }

    fun isMine(stored: String) = stored.isEmpty() || stored.startsWith(PREFIX)

    private fun cipher(mode: Int, nonce: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, key, GCMParameterSpec(128, nonce)) }

    private companion object { const val PREFIX = "folder:v1:" }
}

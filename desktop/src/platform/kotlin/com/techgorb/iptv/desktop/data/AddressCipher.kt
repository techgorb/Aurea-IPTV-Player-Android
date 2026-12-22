package com.techgorb.iptv.desktop.data

import com.techgorb.iptv.nativeapp.data.KeyValueStore
import com.techgorb.iptv.nativeapp.data.SecretStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypts the addresses of playlist entries, which often have the login in them. Asking Windows for
 * each one would be slow with 100,000 entries, so they use one random key, which Windows encrypts.
 */
internal class AddressCipher(settings: KeyValueStore, secrets: SecretStore) {
    private val random = SecureRandom()
    private val key: SecretKeySpec by lazy {
        val saved = runCatching { Base64.getDecoder().decode(secrets.decrypt(settings.getString(SETTING))) }.getOrNull()
        SecretKeySpec(saved?.takeIf { it.size == 32 } ?: ByteArray(32).also {
            // First use, or data brought from another PC: the logins must be entered again there anyway.
            random.nextBytes(it)
            settings.put(SETTING, secrets.encrypt(Base64.getEncoder().encodeToString(it)))
        }, "AES")
    }

    fun seal(address: String): String {
        if (address.isEmpty()) return ""
        val nonce = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce)) }
        return Base64.getEncoder().encodeToString(nonce + cipher.doFinal(address.toByteArray()))
    }

    /** Empty when it was saved on another PC. */
    fun open(sealed: String): String = if (sealed.isEmpty()) "" else runCatching {
        val bytes = Base64.getDecoder().decode(sealed)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, 12)) }
        String(cipher.doFinal(bytes, 12, bytes.size - 12))
    }.getOrDefault("")

    private companion object { const val SETTING = "library.key" }
}

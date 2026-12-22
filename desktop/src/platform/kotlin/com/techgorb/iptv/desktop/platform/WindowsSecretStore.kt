package com.techgorb.iptv.desktop.platform

import com.sun.jna.platform.win32.Crypt32Util
import com.techgorb.iptv.nativeapp.data.SecretStore
import java.util.Base64

/**
 * Encrypts with Windows' own data protection (DPAPI): only this Windows user on this PC can read
 * the text back. Anywhere else, including the same USB stick on another PC, reading it fails.
 */
object WindowsSecretStore : SecretStore {
    private const val PREFIX = "dpapi:v1:"
    /** Ties the saved text to Aurea, so another program can't unlock it by accident. It isn't a secret. */
    private val purpose = "Aurea IPTV Player".toByteArray()

    override fun encrypt(plain: String): String =
        if (plain.isEmpty()) "" else PREFIX + Base64.getEncoder().encodeToString(
            Crypt32Util.cryptProtectData(plain.toByteArray(), purpose, 0, null, null)
        )

    override fun decrypt(stored: String): String {
        if (stored.isEmpty()) return ""
        require(stored.startsWith(PREFIX)) { "Unsupported stored credential format" }
        return String(Crypt32Util.cryptUnprotectData(Base64.getDecoder().decode(stored.removePrefix(PREFIX)), purpose, 0, null))
    }
}

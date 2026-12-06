package com.techgorb.iptv.nativeapp.data

import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** JVM-only password derivation primitive, separated so it can be regression-tested without Android. */
internal object PortableBackupCrypto {
    fun deriveAes256(password: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        require(password.size >= 12) { "Backup password must contain at least 12 characters." }
        require(salt.size == 16) { "Backup salt must be 16 bytes." }
        require(iterations in 200_000..1_000_000) { "Unsupported password derivation work factor." }
        val spec = PBEKeySpec(password, salt, iterations, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}

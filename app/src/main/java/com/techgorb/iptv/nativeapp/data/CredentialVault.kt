package com.techgorb.iptv.nativeapp.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Android hardware-backed when device supports it; no fallback to plain-text passwords. */
internal object CredentialVault {
    private const val ALIAS = "iptv_native_source_password_key_v1"
    private const val PREFIX = "vault:v1:"
    private fun secretKey():SecretKey {
        val store=KeyStore.getInstance("AndroidKeyStore").apply {load(null)}
        (store.getKey(ALIAS,null) as? SecretKey)?.let{return it}
        val generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build())
        return generator.generateKey()
    }
    fun encrypt(plain:String):String {
        if(plain.isEmpty())return ""
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,secretKey())
        val raw=cipher.iv+cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return PREFIX+Base64.encodeToString(raw,Base64.NO_WRAP)
    }
    fun decrypt(value:String):String {
        if(value.isEmpty())return ""
        if(!value.startsWith(PREFIX))error("Unsupported stored credential format")
        val raw=Base64.decode(value.removePrefix(PREFIX),Base64.NO_WRAP)
        require(raw.size>=13) {"Invalid stored credential"}
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,secretKey(),GCMParameterSpec(128,raw.copyOfRange(0,12)))
        return cipher.doFinal(raw.copyOfRange(12,raw.size)).toString(Charsets.UTF_8)
    }
}

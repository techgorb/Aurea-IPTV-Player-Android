import com.techgorb.iptv.nativeapp.data.PortableBackupCrypto
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.AEADBadTagException
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

fun main() {
    val password = "Correct-Horse-Battery-2026".toCharArray()
    val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
    val key1 = PortableBackupCrypto.deriveAes256(password, salt, 310_000)
    val key2 = PortableBackupCrypto.deriveAes256(password, salt, 310_000)
    check(key1.size == 32 && key1.contentEquals(key2)) { "PBKDF2 derivation must be deterministic for a fixed salt." }
    val otherPassword = PortableBackupCrypto.deriveAes256("Different-password-2026".toCharArray(), salt, 310_000)
    check(!key1.contentEquals(otherPassword)) { "Different passwords must derive different keys." }
    val otherSalt = PortableBackupCrypto.deriveAes256(password, ByteArray(16).also { SecureRandom().nextBytes(it) }, 310_000)
    check(!key1.contentEquals(otherSalt)) { "Different salts must derive different keys." }

    val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
    val plaintext = ("IPTV backup payload\n" + "catalogue-row,".repeat(250_000)).toByteArray()
    val encrypt = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(Cipher.ENCRYPT_MODE, SecretKeySpec(key1, "AES"), GCMParameterSpec(128, iv))
    }
    val ciphertext = encrypt.doFinal(plaintext)
    val decrypt = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(Cipher.DECRYPT_MODE, SecretKeySpec(key1, "AES"), GCMParameterSpec(128, iv))
    }
    check(decrypt.doFinal(ciphertext).contentEquals(plaintext)) { "AES-GCM round trip failed." }

    val tampered = ciphertext.clone().also { it[it.size / 2] = (it[it.size / 2].toInt() xor 1).toByte() }
    val tamperRejected = runCatching {
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(key1, "AES"), GCMParameterSpec(128, iv))
        }.doFinal(tampered)
    }.isFailure
    check(tamperRejected) { "Tampered encrypted backup data must fail authentication." }

    val wrongKey = SecretKeySpec(otherPassword, "AES")
    val wrongPasswordRejected = runCatching {
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, wrongKey, GCMParameterSpec(128, iv))
        }.doFinal(ciphertext)
    }.isFailure
    check(wrongPasswordRejected) { "Wrong backup password must fail authentication." }

    check(runCatching { PortableBackupCrypto.deriveAes256("short".toCharArray(), salt, 310_000) }.isFailure)
    check(runCatching { PortableBackupCrypto.deriveAes256(password, salt, 10) }.isFailure)
    println("PASS: portable backup PBKDF2-HMAC-SHA256, AES-256-GCM round-trip, tamper rejection, wrong-password rejection and parameter bounds")
}

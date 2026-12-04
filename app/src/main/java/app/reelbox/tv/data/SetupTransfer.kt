package app.reelbox.tv.data

import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * "Copy setup to another TV": the crypto shared by both TVs (pure Kotlin/JVM, no Android imports,
 * so it can be tested on a PC).
 *
 * The sending TV shows a 6-digit code. The receiving TV asks it for a one-time nonce, proves it knows
 * the code with HMAC-SHA256(code, nonce), and gets the setup back encrypted with AES-256-GCM under a key
 * derived from the code with PBKDF2 (salt = nonce). The code itself never travels over the network.
 */
object SetupTransfer {
    const val KDF_SHA256 = "sha256"
    const val KDF_SHA1 = "sha1"
    const val ITERATIONS = 120_000
    const val CODE_LENGTH = 6
    const val NONCE_BYTES = 16
    const val IV_BYTES = 12

    class Sealed(val iv: ByteArray, val data: ByteArray)

    fun newCode(rng: SecureRandom): String {
        val n = rng.nextInt(1_000_000)
        return n.toString().padStart(CODE_LENGTH, '0')
    }

    fun randomBytes(n: Int, rng: SecureRandom): ByteArray = ByteArray(n).also { rng.nextBytes(it) }

    private const val HEX = "0123456789abcdef"

    fun hex(b: ByteArray): String {
        val sb = StringBuilder(b.size * 2)
        for (x in b) {
            val v = x.toInt() and 0xFF
            sb.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
        }
        return sb.toString()
    }

    /** null if [s] isn't valid hex. */
    fun unhex(s: String): ByteArray? {
        val t = s.trim().lowercase()
        if (t.isEmpty() || t.length % 2 != 0) return null
        val out = ByteArray(t.length / 2)
        for (i in out.indices) {
            val hi = HEX.indexOf(t[i * 2])
            val lo = HEX.indexOf(t[i * 2 + 1])
            if (hi < 0 || lo < 0) return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    /** HMAC-SHA256(key = code bytes, msg = nonce). */
    fun proof(code: String, nonce: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(code.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(nonce)
    }

    /** Constant-time check of a proof sent by the receiving TV. */
    fun proofOk(code: String, nonce: ByteArray, proof: ByteArray): Boolean =
        MessageDigest.isEqual(proof(code, nonce), proof)

    private fun kdfAlgorithm(kdf: String) = if (kdf == KDF_SHA1) "PBKDF2WithHmacSHA1" else "PBKDF2WithHmacSHA256"

    fun supports(kdf: String): Boolean =
        try { SecretKeyFactory.getInstance(kdfAlgorithm(kdf)); true } catch (e: GeneralSecurityException) { false }

    /** PBKDF2-SHA256 where available (Android 8+), else PBKDF2-SHA1 (older Fire OS). */
    fun bestKdf(): String = if (supports(KDF_SHA256)) KDF_SHA256 else KDF_SHA1

    /** 256-bit AES key from the code, salted with the nonce. */
    fun deriveKey(code: String, salt: ByteArray, kdf: String): ByteArray {
        val spec = PBEKeySpec(code.toCharArray(), salt, ITERATIONS, 256)
        try {
            return SecretKeyFactory.getInstance(kdfAlgorithm(kdf)).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    fun encrypt(key: ByteArray, plain: ByteArray, rng: SecureRandom): Sealed {
        val iv = randomBytes(IV_BYTES, rng)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        return Sealed(iv, c.doFinal(plain))
    }

    /** Throws [GeneralSecurityException] (AEADBadTagException) if the key is wrong or the data was changed. */
    fun decrypt(key: ByteArray, iv: ByteArray, data: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        return c.doFinal(data)
    }
}

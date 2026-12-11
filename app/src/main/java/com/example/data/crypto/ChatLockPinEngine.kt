package com.example.data.crypto

import java.security.MessageDigest
import java.security.NoSuchAlgorithmException
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * 100% offline salted PBKDF2-HMAC-SHA256 helper for optional 4-6 digit Conversation Lock PINs.
 * Stores only random 16-byte salt + derived 32-byte digest inside Tink-encrypted DataStore;
 * never persists plaintext PINs and verifies using constant-time byte comparison.
 */
object ChatLockPinEngine {

    const val MIN_PIN_LENGTH = 4
    const val MAX_PIN_LENGTH = 6
    private const val SALT_BYTES = 16
    private const val HASH_BITS = 256
    private const val PBKDF2_ITERATIONS = 120_000

    private val secureRandom = SecureRandom()

    fun isValidPinFormat(pin: String): Boolean {
        return pin.length in MIN_PIN_LENGTH..MAX_PIN_LENGTH && pin.all { it in '0'..'9' }
    }

    /**
     * Generates a fresh random salt and PBKDF2-HMAC-SHA256 digest for [pin].
     * Returns `(saltHex, hashHex)`.
     */
    fun hashPin(pin: String): Pair<String, String> {
        require(isValidPinFormat(pin)) { "PIN must be $MIN_PIN_LENGTH-$MAX_PIN_LENGTH numeric digits" }
        val salt = ByteArray(SALT_BYTES)
        secureRandom.nextBytes(salt)
        val digest = deriveKey(pin, salt)
        return toHex(salt) to toHex(digest)
    }

    /**
     * Verifies [candidatePin] against stored [saltHex] and [hashHex] using constant-time comparison.
     */
    fun verifyPin(candidatePin: String, saltHex: String, hashHex: String): Boolean {
        if (!isValidPinFormat(candidatePin)) return false
        if (saltHex.isBlank() || hashHex.isBlank()) return false
        val salt = fromHexOrNull(saltHex) ?: return false
        val expected = fromHexOrNull(hashHex) ?: return false
        if (salt.size < 8 || expected.isEmpty()) return false
        val actual = deriveKey(candidatePin, salt)
        return MessageDigest.isEqual(actual, expected)
    }

    private fun deriveKey(pin: String, salt: ByteArray): ByteArray {
        val chars = pin.toCharArray()
        val spec = PBEKeySpec(chars, salt, PBKDF2_ITERATIONS, HASH_BITS)
        return try {
            try {
                val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                factory.generateSecret(spec).encoded
            } catch (_: NoSuchAlgorithmException) {
                // Android 7.0-7.1 (API 24-25) has no PBKDF2WithHmacSHA256; without this, setting a Lock PIN
                // silently fails there. Same RFC 2898 output as the platform implementation.
                BackupCryptoEngine.derivePbkdf2HmacSha256Fallback(
                    passphraseBytes = pin.toByteArray(Charsets.UTF_8),
                    salt = salt,
                    iterations = PBKDF2_ITERATIONS,
                    keyLengthBytes = HASH_BITS / 8
                )
            }
        } finally {
            chars.fill('\u0000')
            spec.clearPassword()
        }
    }

    private fun toHex(bytes: ByteArray): String = buildString(bytes.size * 2) {
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            append(HEX_CHARS[v ushr 4])
            append(HEX_CHARS[v and 0x0F])
        }
    }

    private fun fromHexOrNull(hex: String): ByteArray? {
        if (hex.length % 2 != 0) return null
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(hex[i * 2], 16)
            val lo = Character.digit(hex[i * 2 + 1], 16)
            if (hi < 0 || lo < 0) return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    private const val HEX_CHARS = "0123456789abcdef"
}

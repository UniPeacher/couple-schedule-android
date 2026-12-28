package com.unipeacher.schedule.local.sync

import android.net.Uri
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class PairingConfig(
    val serverUrl: String,
    val spaceId: String,
    val authToken: String,
    val e2eeKeyB64: String,
    val role: String
)

object CryptoManager {
    private const val AES_MODE = "AES/GCM/NoPadding"
    private const val KEY_BYTES = 32
    private const val NONCE_BYTES = 12
    private const val TAG_BITS = 128
    private const val B64_FLAGS = Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP

    private val random = SecureRandom()

    fun generateKeyB64(): String {
        val bytes = ByteArray(KEY_BYTES)
        random.nextBytes(bytes)
        return Base64.encodeToString(bytes, B64_FLAGS)
    }

    fun generateToken(): String {
        val bytes = ByteArray(KEY_BYTES)
        random.nextBytes(bytes)
        return Base64.encodeToString(bytes, B64_FLAGS)
    }

    fun generateSpaceId(): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        return bytesToHex(bytes)
    }

    fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        return bytesToHex(digest.digest(input.toByteArray(Charsets.UTF_8)))
    }

    fun encryptJson(plaintextUtf8: String, keyB64: String): Pair<String, String> {
        val keyBytes = decodeKey(keyB64)
        val nonce = ByteArray(NONCE_BYTES)
        random.nextBytes(nonce)
        val cipher = Cipher.getInstance(AES_MODE)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        val ciphertext = cipher.doFinal(plaintextUtf8.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(nonce, B64_FLAGS) to Base64.encodeToString(ciphertext, B64_FLAGS)
    }

    fun decryptJson(nonceB64Url: String, ciphertextB64Url: String, keyB64: String): String {
        val keyBytes = decodeKey(keyB64)
        val nonce = decodeB64Flexible(nonceB64Url)
        require(nonce.size == NONCE_BYTES) { "Invalid GCM nonce length: ${nonce.size}" }
        val ciphertext = decodeB64Flexible(ciphertextB64Url)
        val cipher = Cipher.getInstance(AES_MODE)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        val plain = cipher.doFinal(ciphertext)
        return String(plain, Charsets.UTF_8)
    }

    fun encryptBytes(plain: ByteArray, keyB64: String): ByteArray {
        val keyBytes = decodeKey(keyB64)
        val nonce = ByteArray(NONCE_BYTES)
        random.nextBytes(nonce)
        val cipher = Cipher.getInstance(AES_MODE)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        val ciphertext = cipher.doFinal(plain)
        val out = ByteArray(NONCE_BYTES + ciphertext.size)
        System.arraycopy(nonce, 0, out, 0, NONCE_BYTES)
        System.arraycopy(ciphertext, 0, out, NONCE_BYTES, ciphertext.size)
        return out
    }

    fun decryptBytes(blob: ByteArray, keyB64: String): ByteArray {
        require(blob.size > NONCE_BYTES + 16) { "Encrypted media blob is too short" }
        val keyBytes = decodeKey(keyB64)
        val nonce = blob.copyOfRange(0, NONCE_BYTES)
        val ciphertext = blob.copyOfRange(NONCE_BYTES, blob.size)
        val cipher = Cipher.getInstance(AES_MODE)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        return cipher.doFinal(ciphertext)
    }

    fun buildPairingUri(
        serverUrl: String,
        spaceId: String,
        token: String,
        keyB64: String,
        partnerRole: String
    ): String {
        val normalizedRole = if (partnerRole == "b") "b" else "a"
        return Uri.Builder()
            .scheme("couplesched")
            .authority("pair")
            .appendQueryParameter("s", serverUrl.trim().trimEnd('/'))
            .appendQueryParameter("id", spaceId.trim())
            .appendQueryParameter("t", token.trim())
            .appendQueryParameter("k", keyB64.trim())
            .appendQueryParameter("r", normalizedRole)
            .build()
            .toString()
    }

    fun parsePairingUri(uri: String): PairingConfig? {
        return try {
            val parsed = Uri.parse(uri.trim())
            if (parsed.scheme?.lowercase() != "couplesched") return null
            if (parsed.host?.lowercase() != "pair") return null
            val serverUrl = (parsed.getQueryParameter("s")
                ?: parsed.getQueryParameter("server")
                ?: parsed.getQueryParameter("url")
                ?: "").trim().trimEnd('/')
            val spaceId = (parsed.getQueryParameter("id")
                ?: parsed.getQueryParameter("space_id")
                ?: parsed.getQueryParameter("spaceId")
                ?: "").trim()
            val token = (parsed.getQueryParameter("t")
                ?: parsed.getQueryParameter("token")
                ?: "").trim()
            val keyB64 = (parsed.getQueryParameter("k")
                ?: parsed.getQueryParameter("key")
                ?: "").trim()
            val rawRole = (parsed.getQueryParameter("r")
                ?: parsed.getQueryParameter("role")
                ?: "b").trim().lowercase()
            val role = if (rawRole == "a") "a" else "b"

            if (serverUrl.isBlank() || spaceId.isBlank() || token.isBlank() || keyB64.isBlank()) {
                return null
            }
            if (!serverUrl.startsWith("http://") && !serverUrl.startsWith("https://")) {
                return null
            }
            // Validate key decodes to 32 bytes
            decodeKey(keyB64)
            PairingConfig(
                serverUrl = serverUrl,
                spaceId = spaceId,
                authToken = token,
                e2eeKeyB64 = keyB64,
                role = role
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun decodeKey(keyB64: String): ByteArray {
        val decoded = decodeB64Flexible(keyB64.trim())
        require(decoded.size == KEY_BYTES) { "AES-256 key must be 32 bytes, got ${decoded.size}" }
        return decoded
    }

    private fun decodeB64Flexible(value: String): ByteArray {
        val normalized = value.replace('-', '+').replace('_', '/')
        val padLen = (4 - (normalized.length % 4)) % 4
        val padded = if (padLen > 0) normalized + "=".repeat(padLen) else normalized
        return Base64.decode(padded, Base64.DEFAULT)
    }

    private fun bytesToHex(bytes: ByteArray): String {
        val hexChars = "0123456789abcdef"
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = hexChars[v ushr 4]
            out[i * 2 + 1] = hexChars[v and 0x0F]
        }
        return String(out)
    }
}

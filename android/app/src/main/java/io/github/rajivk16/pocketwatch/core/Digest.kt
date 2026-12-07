package io.github.rajivk16.pocketwatch.core

import java.security.MessageDigest
import java.util.Base64

/** Hashing and encoding helpers shared by pairing, discovery and TLS pinning. */
object Digest {
    private const val BYTE_MASK = 0xff
    private const val HEX = "0123456789abcdef"
    private const val NIBBLE_BITS = 4
    private const val NIBBLE_MASK = 0x0f

    /** SHA-256 of [data]. */
    fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    /** Lowercase hex of the SHA-256 of [data]: the agent's certificate fingerprint format. */
    fun sha256Hex(data: ByteArray): String = hex(sha256(data))

    /** Lowercase hex of [data]. */
    fun hex(data: ByteArray): String {
        val out = StringBuilder(data.size * 2)
        for (b in data) {
            val v = b.toInt() and BYTE_MASK
            out.append(HEX[v ushr NIBBLE_BITS]).append(HEX[v and NIBBLE_MASK])
        }
        return out.toString()
    }

    /** URL-safe base64 without padding, as the agent sends certificates and expects nonces. */
    fun base64Url(data: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(data)

    /** Decodes URL-safe base64 with or without padding; null if it is not valid base64url. */
    fun fromBase64Url(text: String): ByteArray? =
        try {
            Base64.getUrlDecoder().decode(text)
        } catch (_: IllegalArgumentException) {
            null
        }
}

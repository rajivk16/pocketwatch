package io.github.rajivk16.pocketwatch.net

import io.github.rajivk16.pocketwatch.core.Digest

/**
 * The short authentication string both sides show while pairing (SPEC section 2, protocol v3):
 * `code = uint32_be(SHA256(fp_hex + ":" + b64url(n) + ":" + b64url(nl))[0:4]) % 10000`, zero padded to four
 * digits, where `n` is the phone's secret nonce (committed to as [commit] before the laptop's `nl` is known),
 * `nl` the laptop's nonce, and `b64url` unpadded base64url of the raw bytes.
 *
 * The phone computes it from the certificate its pinned connection presented; the laptop from its own. A man in
 * the middle presents a different certificate and, because both nonces are fixed before either is revealed,
 * cannot steer the two codes together: they agree only by a 1 in 10^4 chance per attempt.
 */
object Sas {
    private const val PREFIX_BYTES = 4
    private const val BITS_PER_BYTE = 8
    private const val BYTE_MASK = 0xffL
    private const val MODULUS = 10_000L
    private const val DIGITS = 4

    /** The four-digit code for [fingerprintHex] (any case; lowercased first), [phoneNonce] and [laptopNonce]. */
    fun code(fingerprintHex: String, phoneNonce: ByteArray, laptopNonce: ByteArray): String {
        val text = "${fingerprintHex.lowercase()}:${Digest.base64Url(phoneNonce)}:${Digest.base64Url(laptopNonce)}"
        val hash = Digest.sha256(text.toByteArray(Charsets.UTF_8))
        var v = 0L
        for (i in 0 until PREFIX_BYTES) v = (v shl BITS_PER_BYTE) or (hash[i].toLong() and BYTE_MASK)
        return (v % MODULUS).toString().padStart(DIGITS, '0')
    }

    /** The commitment sent in `/pair/request`: lowercase hex SHA-256 of the raw [nonce] bytes. */
    fun commit(nonce: ByteArray): String = Digest.sha256Hex(nonce)
}

package io.github.rajivk16.pocketwatch.net

import io.github.rajivk16.pocketwatch.core.Digest
import io.github.rajivk16.pocketwatch.core.Untrusted
import io.github.rajivk16.pocketwatch.model.PairingOffer

/**
 * Turns one resolved mDNS announcement into a [PairingOffer], or drops it. Pure, so it is unit-tested.
 *
 * TXT keys (SPEC section 2): `v=2`, `n=<name>`, `fp=<64 hex>`, `p=<paired count>`, and the certificate DER
 * as base64url in ordered chunks `c0`, `c1`, ... of at most 200 characters. The certificate is accepted only
 * if `sha256(DER) == fp` and it parses as X.509; the address must be a private IPv4 on an unprivileged port.
 */
object OfferParser {
    /** Protocol version this app speaks. */
    const val VERSION = "2"
    const val MAX_CHUNK_CHARS = 200

    /** Room for a P-256 certificate many times over; bounds the work on a hostile announcement. */
    const val MAX_CHUNKS = 24
    private const val MAX_NAME = 40
    private const val MAX_PAIRED = 999
    private val FINGERPRINT = Regex("[0-9a-f]{64}")
    private val BASE64URL = Regex("[A-Za-z0-9_-]+")
    private val CHUNK_KEY = Regex("c(\\d{1,3})")
    private const val DEFAULT_NAME = "Laptop"

    /** The offer announced by [txt] at [host]:[port], or null if anything is missing, malformed or unverified. */
    fun parse(serviceName: String, host: String?, port: Int, txt: Map<String, ByteArray?>): PairingOffer? {
        if (host == null || !LanAddress.isPrivateIpv4(host) || port !in LanAddress.PORTS) return null
        val text = decodeTxt(txt)
        if (text["v"] != VERSION) return null
        val fp = text["fp"]?.lowercase()?.takeIf { FINGERPRINT.matches(it) } ?: return null
        val cert = assembleCertificate(text, fp) ?: return null
        val name = Untrusted.text(text["n"], MAX_NAME).ifEmpty { Untrusted.text(serviceName, MAX_NAME) }
            .ifEmpty { DEFAULT_NAME }
        val paired = text["p"]?.toIntOrNull()?.coerceIn(0, MAX_PAIRED) ?: 0
        return PairingOffer(name, host, port, fp, paired, cert)
    }

    /**
     * For finding the already-paired laptop again: the address of an announcement whose `fp` is
     * [fingerprint], or null. Needs no certificate chunks (a v2.1 agent sends none, and the certificate is
     * pinned already, so the connection proves identity).
     */
    fun addressIfFingerprint(host: String?, port: Int, txt: Map<String, ByteArray?>, fingerprint: String): String? {
        if (host == null || !LanAddress.isPrivateIpv4(host) || port !in LanAddress.PORTS) return null
        return host.takeIf { decodeTxt(txt)["fp"]?.lowercase() == fingerprint.lowercase() }
    }

    /**
     * Joins `c0..cN` and decodes them; returns the DER only if it hashes to [fingerprint] and is a certificate.
     * Gaps (a `c3` without a `c2`), oversized chunks, non-base64url characters and too many chunks all reject.
     */
    fun assembleCertificate(txt: Map<String, String>, fingerprint: String): ByteArray? {
        val indices = txt.keys.mapNotNull { CHUNK_KEY.matchEntire(it)?.groupValues?.get(1)?.toIntOrNull() }.sorted()
        if (indices.isEmpty() || indices.size > MAX_CHUNKS) return null
        if (indices != indices.indices.toList()) return null // must be exactly c0, c1, ..., cN
        val joined = StringBuilder()
        for (i in indices) {
            val chunk = txt["c$i"] ?: return null
            if (chunk.isEmpty() || chunk.length > MAX_CHUNK_CHARS || !BASE64URL.matches(chunk)) return null
            joined.append(chunk)
        }
        val der = Digest.fromBase64Url(joined.toString()) ?: return null
        if (Digest.sha256Hex(der) != fingerprint.lowercase()) return null
        return der.takeIf { PinnedTls.parse(it) != null }
    }

    /** TXT values as ASCII text; values with other bytes are dropped. */
    private fun decodeTxt(txt: Map<String, ByteArray?>): Map<String, String> = txt.mapNotNull { (k, v) ->
        if (v == null || v.any { it < 0x20 || it > 0x7e }) null else k to String(v, Charsets.US_ASCII)
    }.toMap()
}

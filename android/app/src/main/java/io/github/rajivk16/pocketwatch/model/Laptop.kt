package io.github.rajivk16.pocketwatch.model

import io.github.rajivk16.pocketwatch.core.Json
import io.github.rajivk16.pocketwatch.core.JsonReader
import io.github.rajivk16.pocketwatch.core.Untrusted

/**
 * The laptop this phone is paired with: where it was last found and the certificate it is pinned to.
 * Not secret (the token lives in the vault, not here).
 */
class PairedLaptop(
    val name: String,
    val host: String,
    val port: Int,
    /** Lowercase hex SHA-256 of [certificate]. */
    val fingerprint: String,
    /** The agent's certificate, DER. */
    val certificate: ByteArray,
    /**
     * A second address of the same laptop for when [host] cannot be reached (normally its Tailscale address,
     * 100.64.0.0/10), on the same [port] and behind the same certificate; null when none is known.
     */
    val alternate: String? = null,
) {
    /** Grouped for reading aloud and comparing by eye: "29FF 33AE 7F8E 78E8". */
    fun shortFingerprint(): String = shortFingerprint(fingerprint)

    /** The same laptop at another address (the alternate stays). */
    fun at(host: String, port: Int) = PairedLaptop(name, host, port, fingerprint, certificate, alternate)

    /** The same laptop with another (or no) alternate address. */
    fun withAlternate(alternate: String?) = PairedLaptop(name, host, port, fingerprint, certificate, alternate)

    override fun equals(other: Any?) = other is PairedLaptop && other.fingerprint == fingerprint &&
        other.host == host && other.port == port && other.name == name && other.alternate == alternate

    override fun hashCode() = fingerprint.hashCode()

    override fun toString() = "PairedLaptop($name, $host:$port, alt=$alternate, ${shortFingerprint()})"

    companion object {
        private const val SHORT_HEX = 16
        private const val GROUP = 4

        /** The first 64 bits of [fingerprint], in groups of four upper-case hex digits. */
        fun shortFingerprint(fingerprint: String): String =
            fingerprint.take(SHORT_HEX).uppercase().chunked(GROUP).joinToString(" ")
    }
}

/**
 * A laptop announcing itself on the network (mDNS), ready to pair with. Built only by
 * `net.OfferParser`, which has already checked that [certificate] hashes to [fingerprint].
 */
class PairingOffer(
    val name: String,
    val host: String,
    val port: Int,
    val fingerprint: String,
    val pairedCount: Int,
    val certificate: ByteArray,
) {
    /** The laptop this offer becomes once paired. */
    fun toLaptop() = PairedLaptop(name, host, port, fingerprint, certificate)

    override fun equals(other: Any?) = other is PairingOffer && other.fingerprint == fingerprint &&
        other.host == host && other.port == port && other.name == name && other.pairedCount == pairedCount

    override fun hashCode() = fingerprint.hashCode()

    override fun toString() = "PairingOffer($name, $host:$port, ${PairedLaptop.shortFingerprint(fingerprint)})"
}

/**
 * `GET /hello`: who answers at an address. [certificate] is the agent's DER certificate as base64url (agents
 * from v3 on send it); it is only a cross-check, the phone always uses the certificate the TLS handshake showed.
 */
data class Hello(
    val version: Int,
    val name: String,
    val fingerprint: String,
    val paired: Int,
    val certificate: String? = null,
    /**
     * The laptop's alternate (Tailscale) addresses from `alt`: at most [LaptopParser.MAX_ALT], each shaped like a
     * dotted quad. Only the shape is checked here; `net.LanAddress` decides whether one may be used.
     */
    val alternates: List<String> = emptyList(),
)

/** One device paired with the laptop (`GET /devices`). Times are epoch seconds when the agent sends numbers. */
data class Device(val id: String, val name: String, val createdS: Long?, val lastSeenS: Long?, val current: Boolean)

/** Bounded parsers for `/hello` and `/devices`. Never throw. */
object LaptopParser {
    private const val MAX_NAME = 40
    private const val MAX_DEVICES = 32
    private const val MAX_DEVICE_ID = 64
    private const val MAX_COUNT = 999
    private const val MAX_VERSION = 99
    private const val MAX_EPOCH_S = 100_000_000_000L
    private const val MAX_CERT_CHARS = 3000
    private val FINGERPRINT = Regex("[0-9a-f]{64}")
    private val BASE64URL = Regex("[A-Za-z0-9_-]+")
    private val DOTTED_QUAD = Regex("\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}")
    private const val MAX_ALT_SCANNED = 8

    /** At most this many alternate addresses are kept from `/hello`. */
    const val MAX_ALT = 2

    /** Parses a `/hello` body; null unless it carries a well-formed fingerprint. */
    fun hello(body: String): Hello? {
        val o = JsonReader.parseObject(body) ?: return null
        val fp = o.str("fp")?.lowercase()?.takeIf { FINGERPRINT.matches(it) } ?: return null
        return Hello(
            version = Untrusted.clampInt(o.num("v"), 0, MAX_VERSION) ?: 0,
            name = Untrusted.text(o.str("name"), MAX_NAME),
            fingerprint = fp,
            paired = Untrusted.clampInt(o.num("paired"), 0, MAX_COUNT) ?: 0,
            certificate = o.str("cert")?.takeIf { it.length <= MAX_CERT_CHARS && BASE64URL.matches(it) },
            alternates = o.arr("alt")?.items.orEmpty().asSequence().take(MAX_ALT_SCANNED)
                .mapNotNull { (it as? Json.Str)?.value?.takeIf(DOTTED_QUAD::matches) }
                .distinct().take(MAX_ALT).toList(),
        )
    }

    /** Parses a `/devices` body; entries without an id are dropped. */
    fun devices(body: String): List<Device> {
        val arr = JsonReader.parseObject(body)?.arr("devices") ?: return emptyList()
        return arr.items.asSequence().mapNotNull { it as? Json.Obj }.mapNotNull { d ->
            val id = Untrusted.text(d.str("id"), MAX_DEVICE_ID)
            if (id.isEmpty()) null
            else Device(
                id = id,
                name = Untrusted.text(d.str("name"), MAX_NAME),
                createdS = Untrusted.clampLong(d.num("created"), 0, MAX_EPOCH_S),
                lastSeenS = Untrusted.clampLong(d.num("last_seen"), 0, MAX_EPOCH_S),
                current = d.bool("current") ?: false,
            )
        }.take(MAX_DEVICES).toList()
    }
}

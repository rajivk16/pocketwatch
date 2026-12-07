package io.github.rajivk16.pocketwatch.net

import io.github.rajivk16.pocketwatch.core.Digest
import io.github.rajivk16.pocketwatch.model.PairedLaptop
import io.github.rajivk16.pocketwatch.model.PairingOffer
import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder

/** Address rules shared by every way of learning where the laptop is. */
object LanAddress {
    /** Dotted decimal with canonical octets only: "0" or no leading zero ("010" reads as octal to some resolvers). */
    private val IPV4 = Regex("(0|[1-9]\\d{0,2})\\.(0|[1-9]\\d{0,2})\\.(0|[1-9]\\d{0,2})\\.(0|[1-9]\\d{0,2})")
    private const val OCTET_MAX = 255

    /** Ports the agent may use: never a privileged one. */
    val PORTS = 1024..65535

    /**
     * An address the agent serves: RFC 1918, link-local, or Tailscale's 100.64.0.0/10 (the CGNAT block, see
     * [isTailnetIpv4]) IPv4, as a canonical dotted quad. "Private" here includes that Tailscale range, which is
     * private to the owner's tailnet. Octets with a leading zero are refused, so the address checked is the
     * address every resolver connects to. Used for the LAN address and for the alternate one alike.
     */
    fun isPrivateIpv4(host: String): Boolean {
        val o = octets(host) ?: return false
        return o[0] == 10 ||
            (o[0] == 172 && o[1] in 16..31) ||
            (o[0] == 192 && o[1] == 168) ||
            (o[0] == 169 && o[1] == 254) ||
            isTailnet(o)
    }

    /** A canonical dotted quad in 100.64.0.0/10 (100.64.0.0 to 100.127.255.255), where Tailscale numbers devices. */
    fun isTailnetIpv4(host: String): Boolean = octets(host)?.let(::isTailnet) ?: false

    /**
     * [text] as an alternate address for the paired laptop, or null if it may not be one: trimmed, then it must
     * pass [isPrivateIpv4] (so a Tailscale or a private address, never a public one, never leading zeros).
     */
    fun alternate(text: String): String? = text.trim().takeIf(::isPrivateIpv4)

    private fun isTailnet(o: List<Int>) = o[0] == 100 && o[1] in 64..127

    private fun octets(host: String): List<Int>? {
        val m = IPV4.matchEntire(host) ?: return null
        val o = m.groupValues.drop(1).map { it.toIntOrNull() ?: return null }
        return o.takeIf { all -> all.all { it in 0..OCTET_MAX } }
    }
}

/**
 * What the laptop's QR code carries (the fallback to discovery pairing):
 *   pocketwatch://pair?h=192.168.1.83&p=8765&f=<sha256 of the certificate>&c=<certificate>&n=<name>
 * Current agents put no secret in it: the phone then pairs with the code-and-approval flow, with this
 * certificate already pinned. Agents before Pocketwatch 1.0 also sent `t=<shared token>`, saved directly.
 *
 * The link is untrusted input (any website or QR can open it), so it is parsed strictly, only private
 * IPv4 hosts are accepted, and the app always asks the person to confirm before saving anything.
 */
class PairingLink(val laptop: PairedLaptop, val token: String?) {
    override fun toString() = "PairingLink($laptop)" // never print the token

    /** The laptop as a pairing offer, for the approval flow (a link without a token). */
    fun offer(): PairingOffer = PairingOffer(laptop.name, laptop.host, laptop.port, laptop.fingerprint, 0, laptop.certificate)

    companion object {
        private val TOKEN = Regex("[A-Za-z0-9_-]{16,128}")
        private val FINGERPRINT = Regex("[0-9a-f]{64}")
        private val CERT = Regex("[A-Za-z0-9_-]+")
        private val NAME = Regex("[A-Za-z0-9 ._-]{1,40}")
        private val CERT_CHARS = 100..3000
        private const val DEFAULT_NAME = "Laptop"

        /** The token format the agent issues; shared with the discovery pairing flow. */
        fun isValidToken(token: String) = TOKEN.matches(token)

        /** Parses [text] as a pairing link, or null if anything about it is off. Never throws. */
        fun parse(text: String): PairingLink? {
            val uri = try {
                URI(text.trim())
            } catch (_: URISyntaxException) {
                return null
            }
            if (uri.scheme != "pocketwatch" || uri.authority != "pair") return null
            val q = query(uri.rawQuery ?: return null) ?: return null

            val host = q["h"] ?: return null
            val port = q["p"]?.toIntOrNull() ?: return null
            val token = q["t"]
            val fp = q["f"]?.lowercase() ?: return null
            val cert = q["c"]?.takeIf { it.length in CERT_CHARS && CERT.matches(it) }?.let(Digest::fromBase64Url)
                ?: return null
            val name = q["n"]?.takeIf { NAME.matches(it) } ?: DEFAULT_NAME

            if (!LanAddress.isPrivateIpv4(host) || port !in LanAddress.PORTS) return null
            if ((token != null && !isValidToken(token)) || !FINGERPRINT.matches(fp)) return null
            // The certificate must be a real X.509 certificate and must be the one the fingerprint names.
            if (Digest.sha256Hex(cert) != fp || PinnedTls.parse(cert) == null) return null
            return PairingLink(PairedLaptop(name, host, port, fp, cert), token)
        }

        private fun query(raw: String): Map<String, String>? = try {
            raw.split('&').mapNotNull { part ->
                val i = part.indexOf('=')
                if (i <= 0) null else part.substring(0, i) to URLDecoder.decode(part.substring(i + 1), "UTF-8")
            }.toMap()
        } catch (_: IllegalArgumentException) {
            null // a bad %-escape
        }
    }
}

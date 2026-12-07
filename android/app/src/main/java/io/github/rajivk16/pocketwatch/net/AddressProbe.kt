package io.github.rajivk16.pocketwatch.net

import android.annotation.SuppressLint
import io.github.rajivk16.pocketwatch.core.Digest
import io.github.rajivk16.pocketwatch.model.PairingOffer
import java.io.IOException
import java.net.InetSocketAddress
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/** What answered at an address typed in (or injected by a debug build). */
sealed interface ProbeResult {
    /** A laptop agent, ready to pair with through the normal [PairingFlow]. */
    data class Found(val offer: PairingOffer) : ProbeResult

    /** Not a private IPv4 address on an unprivileged port. */
    data object BadAddress : ProbeResult

    /** Nothing answered (asleep, wrong address, blocked). */
    data object NoAnswer : ProbeResult

    /** Something answered, but not a laptop agent this app can pair with. */
    data object NotAgent : ProbeResult

    /** The agent's own description of its certificate does not match the one it presented. */
    data object Mismatch : ProbeResult
}

/** Reads the certificate a TLS server presents, without trusting it or sending anything. */
fun interface CertificateCapture {
    /** The DER of the leaf certificate presented at [host]:[port], or null if no handshake got that far. */
    fun presented(host: String, port: Int): ByteArray?
}

/**
 * "Pair by address", for networks that block mDNS (client isolation): learn who answers at a host without
 * trusting anyone, then pair through the normal SAS flow.
 *
 * 1. [capture] performs a TLS handshake only to read the presented certificate; it refuses that certificate,
 *    so not one byte of HTTP crosses the unverified connection.
 * 2. `GET /hello` over TLS pinned to exactly that certificate; its fingerprint (and certificate, when sent) must
 *    match what the handshake showed.
 * 3. The result is a [PairingOffer] like one from discovery. Authentication is the code comparison on the laptop:
 *    a machine in the middle presents another certificate, so the laptop and the phone show different codes.
 *
 * Blocking; run on a worker thread. Never throws.
 */
class AddressProbe(private val transport: Transport, private val capture: CertificateCapture = TlsCertificateCapture()) {

    /** Probes [host]:[port]. */
    fun probe(host: String, port: Int = DEFAULT_PORT): ProbeResult {
        val h = host.trim()
        if (!LanAddress.isPrivateIpv4(h) || port !in LanAddress.PORTS) return ProbeResult.BadAddress
        val der = capture.presented(h, port) ?: return ProbeResult.NoAnswer
        if (PinnedTls.parse(der) == null) return ProbeResult.NotAgent
        val fp = Digest.sha256Hex(der)
        val hello = AgentClient.hello(transport, Endpoint(h, port, der)) ?: return ProbeResult.NotAgent
        if (hello.version < MIN_VERSION) return ProbeResult.NotAgent
        if (hello.fingerprint != fp) return ProbeResult.Mismatch
        val announced = hello.certificate?.let(Digest::fromBase64Url)
        if (hello.certificate != null && announced?.contentEquals(der) != true) return ProbeResult.Mismatch
        return ProbeResult.Found(PairingOffer(hello.name.ifEmpty { DEFAULT_NAME }, h, port, fp, hello.paired, der))
    }

    companion object {
        /** The agent's port unless it was started with another. */
        const val DEFAULT_PORT = 8765
        private const val MIN_VERSION = 2
        private const val DEFAULT_NAME = "Laptop"
    }
}

/**
 * The real [CertificateCapture]: a TLS handshake whose trust manager records the server's leaf certificate and
 * then refuses it, always. Because it refuses, the handshake fails and nothing is ever sent or read over the
 * connection; the certificate is only used afterwards as the single pinned trust anchor of a new connection.
 */
class TlsCertificateCapture : CertificateCapture {
    override fun presented(host: String, port: Int): ByteArray? {
        val recorder = RefusingRecorder()
        return try {
            val ctx = SSLContext.getInstance("TLS")
            ctx.init(null, arrayOf(recorder), null)
            (ctx.socketFactory.createSocket() as SSLSocket).use { s ->
                s.soTimeout = READ_TIMEOUT_MS
                s.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
                s.startHandshake()
            }
            recorder.leaf // never reached: the recorder refuses every certificate
        } catch (_: IOException) {
            recorder.leaf
        } catch (_: RuntimeException) {
            recorder.leaf
        } catch (_: java.security.GeneralSecurityException) {
            null
        }
    }

    /**
     * Records the presented chain's leaf and rejects it. It never accepts anything (both checks always throw),
     * which is the opposite of the trust-all managers this lint check guards against.
     */
    @SuppressLint("CustomX509TrustManager")
    private class RefusingRecorder : X509TrustManager {
        @Volatile var leaf: ByteArray? = null

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            leaf = chain?.firstOrNull()?.encoded
            throw CertificateException(REFUSED)
        }

        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) =
            throw CertificateException(REFUSED)

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 1500
        const val READ_TIMEOUT_MS = 2500
        const val REFUSED = "probe only"
    }
}

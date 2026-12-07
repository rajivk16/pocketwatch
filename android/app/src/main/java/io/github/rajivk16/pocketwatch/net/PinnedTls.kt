package io.github.rajivk16.pocketwatch.net

import java.io.ByteArrayInputStream
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory

/**
 * Trust exactly one certificate: the laptop's own, delivered by the pairing link or the verified mDNS
 * announcement.
 *
 * The platform does the checking (a key store holding that single certificate as the only trust anchor,
 * standard path validation and expiry). No certificate authority is consulted, so a rogue device on the
 * Wi-Fi cannot impersonate the laptop, and there is no custom trust code to get wrong.
 */
object PinnedTls {
    /** Parses DER into a certificate, or null if it is not a valid X.509 certificate. */
    fun parse(der: ByteArray): X509Certificate? =
        try {
            CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(der)) as? X509Certificate
        } catch (_: CertificateException) {
            null
        }

    /**
     * The laptop may move to another address; what identifies it is its certificate, not its IP.
     * This accepts a connection only if the peer presented exactly the pinned certificate.
     */
    fun verifier(der: ByteArray): HostnameVerifier = HostnameVerifier { _, session ->
        runCatching { session.peerCertificates.first().encoded.contentEquals(der) }.getOrDefault(false)
    }

    /** A socket factory whose only trust anchor is [der]; null if [der] is not a certificate. */
    fun socketFactory(der: ByteArray): SSLSocketFactory? {
        val cert = parse(der) ?: return null
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("laptop", cert)
        }
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(null, tmf.trustManagers, null)
        return ctx.socketFactory
    }
}

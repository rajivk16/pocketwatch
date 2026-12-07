package io.github.rajivk16.pocketwatch.net

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

/** Where an agent listens and the certificate it must present. */
class Endpoint(val host: String, val port: Int, val certificate: ByteArray) {
    override fun toString() = "Endpoint($host:$port)"
}

/** One HTTP request to the agent. [token] goes in `X-Token` when set; [body] is JSON. */
data class Request(
    val method: String,
    val path: String,
    val token: String? = null,
    val body: String? = null,
    val readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
) {
    // Never print the token.
    override fun toString() = "Request($method $path)"

    companion object {
        /** Long enough for a busy laptop, short enough to notice a sleeping one within a poll or two. */
        const val DEFAULT_READ_TIMEOUT_MS = 2500
    }
}

/** How an exchange ended, without exceptions. */
sealed interface Exchange {
    /** The agent answered (any status). [body] is at most [HttpsTransport.MAX_BODY_BYTES]. */
    data class Response(val status: Int, val body: String) : Exchange

    /** No answer: timeout, refused, no route, reset. */
    data object Unreachable : Exchange

    /** Something answered with a certificate other than the pinned one. */
    data object CertMismatch : Exchange

    /** The answer was larger than the agent ever sends; dropped unread. */
    data object Oversized : Exchange
}

/** Sends one request; injectable so the client can be tested with a fake. Implementations never throw. */
fun interface Transport {
    /** Performs [request] against [endpoint]. Blocking; call off the main thread. */
    fun exchange(endpoint: Endpoint, request: Request): Exchange
}

/**
 * The real transport: HTTPS pinned to [Endpoint.certificate] (only trust anchor and hostname check by
 * certificate equality), no redirects, no caches, bounded reads.
 */
class HttpsTransport : Transport {
    override fun exchange(endpoint: Endpoint, request: Request): Exchange {
        val factory = PinnedTls.socketFactory(endpoint.certificate) ?: return Exchange.CertMismatch
        return try {
            val c = URL("https://${endpoint.host}:${endpoint.port}${request.path}").openConnection() as HttpsURLConnection
            c.sslSocketFactory = factory
            c.hostnameVerifier = PinnedTls.verifier(endpoint.certificate)
            c.requestMethod = request.method
            c.connectTimeout = CONNECT_TIMEOUT_MS
            c.readTimeout = request.readTimeoutMs
            c.useCaches = false
            c.instanceFollowRedirects = false
            request.token?.let { c.setRequestProperty("X-Token", it) }
            try {
                send(c, request.body)
                val status = c.responseCode
                val stream = if (status in HTTP_OK_RANGE) c.inputStream else c.errorStream
                val body = stream?.let(::readCapped) ?: ""
                Exchange.Response(status, body)
            } finally {
                c.disconnect()
            }
        } catch (_: TooLarge) {
            Exchange.Oversized
        } catch (e: SSLPeerUnverifiedException) {
            classify(e)
        } catch (e: SSLHandshakeException) {
            classify(e)
        } catch (_: IOException) {
            Exchange.Unreachable
        } catch (_: RuntimeException) {
            // e.g. a malformed host string; never let it reach the poll loop
            Exchange.Unreachable
        }
    }

    private fun send(c: HttpsURLConnection, body: String?) {
        if (body == null) return
        val bytes = body.toByteArray(Charsets.UTF_8)
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        c.setFixedLengthStreamingMode(bytes.size)
        c.outputStream.use { it.write(bytes) }
    }

    /** A certificate problem anywhere in the cause chain means "not our laptop"; anything else is transient. */
    private fun classify(e: IOException): Exchange {
        if (e is SSLPeerUnverifiedException) return Exchange.CertMismatch
        val chain = generateSequence<Throwable>(e) { it.cause }
        return if (chain.any { it is CertificateException || it is CertPathValidatorException }) Exchange.CertMismatch
        else Exchange.Unreachable
    }

    private class TooLarge : IOException("response too large")

    /** Replies are small JSON; refuse anything bigger instead of buffering whatever a server sends. */
    private fun readCapped(input: InputStream): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(READ_CHUNK)
        input.use {
            while (true) {
                val n = it.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > MAX_BODY_BYTES) throw TooLarge()
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    companion object {
        /** The biggest body accepted. A full Stats v2 body is under 8 KiB; run output under 4 KiB. */
        const val MAX_BODY_BYTES = 64 * 1024
        private const val CONNECT_TIMEOUT_MS = 1500
        private const val READ_CHUNK = 4096
        private val HTTP_OK_RANGE = 200..299
    }
}

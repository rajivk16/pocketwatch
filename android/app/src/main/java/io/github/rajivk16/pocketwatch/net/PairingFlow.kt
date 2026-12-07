package io.github.rajivk16.pocketwatch.net

import io.github.rajivk16.pocketwatch.core.Clock
import io.github.rajivk16.pocketwatch.core.Digest
import io.github.rajivk16.pocketwatch.core.Json
import io.github.rajivk16.pocketwatch.core.JsonReader
import io.github.rajivk16.pocketwatch.core.Sleeper
import io.github.rajivk16.pocketwatch.core.Untrusted
import io.github.rajivk16.pocketwatch.model.LaptopParser
import io.github.rajivk16.pocketwatch.model.PairingOffer
import java.security.SecureRandom

/** How a discovery pairing ended. */
sealed interface PairingResult {
    /** Approved on the laptop; the token is already stored. */
    data class Approved(val deviceId: String) : PairingResult

    /** The person pressed Deny on the laptop. */
    data object Denied : PairingResult

    /** The laptop's request expired (90 s) before anyone answered. */
    data object Expired : PairingResult

    /** We gave up waiting ([PairingFlow.TIMEOUT_MS]). */
    data object TimedOut : PairingResult

    /** The caller cancelled. */
    data object Cancelled : PairingResult

    /**
     * The laptop's code differs from ours: someone in the middle, or a different certificate than announced.
     * Nothing was stored. [ours] and [theirs] are shown so the person understands why.
     */
    data class CodeMismatch(val ours: String, val theirs: String) : PairingResult

    /** Another pairing request is already pending on the laptop (409). */
    data object Busy : PairingResult

    /** Too many pairing requests from this address (429); try again in a few minutes. */
    data object RateLimited : PairingResult

    /** The laptop did not answer, or answered with a certificate other than the announced one. */
    data object Unreachable : PairingResult

    /** The laptop runs an agent older than protocol v3 ([version]); it must be updated before pairing. */
    data class AgentOutdated(val version: Int) : PairingResult

    /** The laptop answered something we cannot use. */
    data class Failed(val status: Int) : PairingResult
}

/**
 * Zero-typing pairing with an announced laptop (SPEC section 2, protocol v3, commit-then-reveal). Every request
 * goes over TLS pinned to the offer's verified certificate.
 * 1. `GET /hello`: an agent older than [MIN_PROTOCOL] cannot do this flow, so it ends in
 *    [PairingResult.AgentOutdated] before anything else is sent.
 * 2. Pick a secret 16-byte nonce `n`; POST `/pair/request` with only its commitment `sha256(n)` ([Sas.commit]).
 *    The laptop answers with its own nonce `nl`. Neither side has a code yet.
 * 3. POST `/pair/reveal` with `n`. The laptop checks it against the commitment and only then shows its dialog;
 *    its reply carries the code it shows.
 * 4. Compute our own code ([Sas.code]) from the certificate this pinned connection presented, `n` and `nl`; a
 *    reply code that differs aborts ([PairingResult.CodeMismatch]) before anything is shown as matching.
 * 5. Show the code ([run]'s `onCode`) and poll `/pair/status` every [POLL_MS] for up to [TIMEOUT_MS]; on
 *    approval, store the per-device token through [store].
 *
 * Because `n` is committed before `nl` is known and `nl` is sent before `n` is revealed, someone in the middle
 * cannot search for nonces that make two different certificates give the same code; each attempt matches by
 * chance with probability 1 in 10^4, is rate limited by the laptop, and still needs a person to press Yes.
 *
 * Blocking; run on a worker thread. Never throws.
 */
class PairingFlow(
    private val transport: Transport,
    private val store: CredentialStore,
    private val clock: Clock = Clock.System,
    private val sleeper: Sleeper = Sleeper { Thread.sleep(it) },
    private val nonceBytes: () -> ByteArray = ::secureNonce,
) {
    /**
     * Pairs with [offer], announcing this phone as [deviceName]. [onCode] receives the verified code to show;
     * [cancelled] is checked between steps and polls.
     */
    fun run(
        offer: PairingOffer,
        deviceName: String,
        onCode: (String) -> Unit = {},
        cancelled: () -> Boolean = { false },
    ): PairingResult {
        val endpoint = Endpoint(offer.host, offer.port, offer.certificate)
        hello(endpoint)?.let { return it }
        if (cancelled()) return PairingResult.Cancelled

        val nonce = nonceBytes()
        val name = Untrusted.text(deviceName, MAX_DEVICE_NAME).ifEmpty { DEFAULT_DEVICE }
        val ask = post(endpoint, "/pair/request", Json.objectOf("device" to name, "commit" to Sas.commit(nonce)))
        val asked = when (ask) {
            is Exchange.Response -> ask
            else -> return transportFailure(ask)
        }
        when (asked.status) {
            HTTP_ACCEPTED, HTTP_OK -> Unit
            HTTP_CONFLICT -> return PairingResult.Busy
            HTTP_TOO_MANY -> return PairingResult.RateLimited
            else -> return PairingResult.Failed(asked.status)
        }
        val body = JsonReader.parseObject(asked.body) ?: return PairingResult.Failed(Reply.MALFORMED)
        val id = body.str("id")?.takeIf { PAIR_ID.matches(it) } ?: return PairingResult.Failed(Reply.MALFORMED)
        val laptopNonce = body.str("nl")?.takeIf { NONCE.matches(it) }?.let(Digest::fromBase64Url)
            ?.takeIf { it.size == NONCE_BYTES } ?: return PairingResult.Failed(Reply.MALFORMED)
        if (cancelled()) return PairingResult.Cancelled // never revealed: the laptop frees the request in 15 s

        val shown = when (val ex = post(endpoint, "/pair/reveal", Json.objectOf("id" to id, "nonce" to Digest.base64Url(nonce)))) {
            is Exchange.Response -> ex
            else -> return transportFailure(ex)
        }
        when (shown.status) {
            HTTP_OK -> Unit
            HTTP_NOT_FOUND, HTTP_GONE -> return PairingResult.Expired
            HTTP_TOO_MANY -> return PairingResult.RateLimited
            else -> return PairingResult.Failed(shown.status)
        }
        val theirs = JsonReader.parseObject(shown.body)?.str("code")?.takeIf { CODE.matches(it) }
            ?: return PairingResult.Failed(Reply.MALFORMED)
        // The certificate this pinned connection presented, not a fingerprint someone told us.
        val ours = Sas.code(Digest.sha256Hex(offer.certificate), nonce, laptopNonce)
        if (ours != theirs) return PairingResult.CodeMismatch(ours, theirs)
        onCode(ours)
        return poll(offer, endpoint, id, cancelled)
    }

    /** Null when the laptop speaks protocol v3 or later; otherwise how the pairing ends. */
    private fun hello(endpoint: Endpoint): PairingResult? {
        val ex = transport.exchange(endpoint, Request("GET", "/hello"))
        if (ex !is Exchange.Response) return transportFailure(ex)
        if (ex.status == HTTP_TOO_MANY) return PairingResult.RateLimited
        if (ex.status != HTTP_OK) return PairingResult.Failed(ex.status)
        val hello = LaptopParser.hello(ex.body) ?: return PairingResult.Failed(Reply.MALFORMED)
        return if (hello.version < MIN_PROTOCOL) PairingResult.AgentOutdated(hello.version) else null
    }

    private fun post(endpoint: Endpoint, path: String, body: String) = transport.exchange(endpoint, Request("POST", path, body = body))

    private fun transportFailure(ex: Exchange): PairingResult = when (ex) {
        Exchange.Oversized -> PairingResult.Failed(Reply.MALFORMED)
        else -> PairingResult.Unreachable
    }

    private fun poll(offer: PairingOffer, endpoint: Endpoint, id: String, cancelled: () -> Boolean): PairingResult {
        val deadline = clock.elapsedMs() + TIMEOUT_MS
        while (clock.elapsedMs() < deadline) {
            sleeper.sleep(POLL_MS)
            if (cancelled()) return PairingResult.Cancelled
            val ex = transport.exchange(endpoint, Request("GET", "/pair/status?id=$id"))
            if (ex !is Exchange.Response) continue // a dropped poll is not the end of the pairing
            if (ex.status == HTTP_NOT_FOUND) return PairingResult.Expired
            if (ex.status != HTTP_OK) continue
            val o = JsonReader.parseObject(ex.body) ?: continue
            when (o.str("state")) {
                STATE_PENDING -> Unit
                STATE_DENIED -> return PairingResult.Denied
                STATE_EXPIRED -> return PairingResult.Expired
                STATE_APPROVED -> {
                    val token = o.str("token")?.takeIf(PairingLink::isValidToken)
                        ?: return PairingResult.Failed(Reply.MALFORMED)
                    val deviceId = Untrusted.text(o.str("device_id"), MAX_DEVICE_ID)
                    return if (store.save(offer.toLaptop(), token)) PairingResult.Approved(deviceId)
                    else PairingResult.Failed(STORE_FAILED)
                }
            }
        }
        return PairingResult.TimedOut
    }

    companion object {
        /** How often the approval is checked. */
        const val POLL_MS = 1000L

        /** A little longer than the laptop's 90 s request, so its "expired" arrives before we give up. */
        const val TIMEOUT_MS = 95_000L

        /** How long the laptop's whole request lives (SPEC: 90 s from `/pair/request`). */
        const val LAPTOP_EXPIRY_MS = 90_000L

        /** Nonce size in bytes (SPEC: 16 random bytes, both sides). */
        const val NONCE_BYTES = 16

        /** The first `/hello` version with commit-then-reveal pairing. */
        const val MIN_PROTOCOL = 3

        /** [PairingResult.Failed.status] when the approved token could not be stored (Keystore refused). */
        const val STORE_FAILED = -2

        private const val MAX_DEVICE_NAME = 40
        private const val MAX_DEVICE_ID = 64
        private const val DEFAULT_DEVICE = "Phone"
        private val PAIR_ID = Regex("[A-Za-z0-9_-]{22,128}")
        private val CODE = Regex("[0-9]{4}")
        private val NONCE = Regex("[A-Za-z0-9_-]{22}(==)?")

        private const val HTTP_OK = 200
        private const val HTTP_ACCEPTED = 202
        private const val HTTP_NOT_FOUND = 404
        private const val HTTP_CONFLICT = 409
        private const val HTTP_GONE = 410
        private const val HTTP_TOO_MANY = 429

        private const val STATE_PENDING = "pending"
        private const val STATE_APPROVED = "approved"
        private const val STATE_DENIED = "denied"
        private const val STATE_EXPIRED = "expired"

        private val random = SecureRandom()

        private fun secureNonce(): ByteArray = ByteArray(NONCE_BYTES).also(random::nextBytes)
    }
}

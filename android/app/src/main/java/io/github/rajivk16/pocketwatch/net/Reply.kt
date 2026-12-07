package io.github.rajivk16.pocketwatch.net

import io.github.rajivk16.pocketwatch.model.PairedLaptop
import io.github.rajivk16.pocketwatch.model.PollOutcome
import io.github.rajivk16.pocketwatch.model.Route

/** The typed result of one authenticated call to the agent. Nothing in the net layer throws to callers. */
sealed interface Reply<out T> {
    /** The agent answered 2xx with a usable body. */
    data class Ok<T>(val value: T) : Reply<T>

    /** No laptop is paired, so nothing was sent. */
    data object Unpaired : Reply<Nothing>

    /** 401/403: our token is not (or no longer) valid. */
    data object Unauthorized : Reply<Nothing>

    /** 429: the agent locked us out for a while. */
    data object Locked : Reply<Nothing>

    /** Something answered with a certificate other than the paired one. */
    data object CertMismatch : Reply<Nothing>

    /** No answer at all. */
    data object Unreachable : Reply<Nothing>

    /** The agent answered, but with an unexpected status or a body we could not use. */
    data class Failed(val status: Int) : Reply<Nothing>

    /** The value when [Ok], else null. */
    fun valueOrNull(): T? = (this as? Ok<T>)?.value

    /** How a `/stats` poll with this result moves the state machine. */
    fun toOutcome(): PollOutcome = when (this) {
        is Ok -> PollOutcome.OK
        Unauthorized -> PollOutcome.UNAUTHORIZED
        Locked -> PollOutcome.LOCKED
        CertMismatch -> PollOutcome.CERT_MISMATCH
        Unpaired, Unreachable, is Failed -> PollOutcome.UNREACHABLE
    }

    companion object {
        /** [Failed.status] used when the body was oversized or unparseable. */
        const val MALFORMED = -1
    }
}

/**
 * What an authenticated call needs: where to go and which token to present. [alternate] is the same laptop at
 * its second address (Tailscale), same port and certificate, when one is known.
 */
class Credentials(val endpoint: Endpoint, val token: String, val alternate: Endpoint? = null) {
    /** The endpoint for [route], or null when that route has no address. */
    fun endpoint(route: Route): Endpoint? = if (route == Route.LAN) endpoint else alternate

    // Never print the token.
    override fun toString() = "Credentials($endpoint, alt=$alternate)"

    companion object {
        /**
         * The credentials for [laptop] with [token]. Its alternate is used only if it passes
         * [LanAddress.isPrivateIpv4] and differs from the main address; the certificate pin is the same for both.
         */
        fun of(laptop: PairedLaptop, token: String): Credentials {
            val alt = laptop.alternate?.takeIf { LanAddress.isPrivateIpv4(it) && it != laptop.host }
            return Credentials(
                Endpoint(laptop.host, laptop.port, laptop.certificate),
                token,
                alt?.let { Endpoint(it, laptop.port, laptop.certificate) },
            )
        }
    }
}

/** Read access to the stored pairing; implemented by the data layer. */
fun interface CredentialSource {
    /** The current credentials, or null when not paired. Cheap enough to call on every poll. */
    fun credentials(): Credentials?
}

/** Write access to the stored pairing; implemented by the data layer. */
interface CredentialStore : CredentialSource {
    /** Stores a newly approved pairing; [token] must be kept encrypted at rest. False if it could not be stored. */
    fun save(laptop: PairedLaptop, token: String): Boolean

    /** Records that the paired laptop now answers at [host]:[port] (found again by discovery). */
    fun updateAddress(host: String, port: Int)
}

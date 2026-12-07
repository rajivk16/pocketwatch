package io.github.rajivk16.pocketwatch.net

import io.github.rajivk16.pocketwatch.core.Clock
import io.github.rajivk16.pocketwatch.core.Digest
import io.github.rajivk16.pocketwatch.core.Sleeper
import io.github.rajivk16.pocketwatch.model.PairedLaptop

/** Shared test data: a real (public) agent certificate, used only as a fixture. */
object Fixtures {
    const val CERT_B64 = "MIIBgTCCASegAwIBAgIURa0YFxI-ddSM1eQu_czATJW54PAwCgYIKoZIzj0EAwIwHjEcMBoGA1UEAwwTbGFwdG9wLXdpZGdldC1hZ2VudDAeFw0yNjExMjQyMTE2NDhaFw0zNjExMjIyMTE2NDhaMB4xHDAaBgNVBAMME2xhcHRvcC13aWRnZXQtYWdlbnQwWTATBgcqhkjOPQIBBggqhkjOPQMBBwNCAATbaJGydNieq6obRICjvmvVw5hjjBJ2ERnxA56V6RuU4ptjkF9weculK5Zk9pBIPfCunlOnJnPPFZ1jza9cAx1lo0MwQTAxBgNVHREEKjAogg9MQVBUT1AtVVRCSkEyMEmCCWxvY2FsaG9zdIcEfwAAAYcEwKgB8DAMBgNVHRMBAf8EAjAAMAoGCCqGSM49BAMCA0gAMEUCIQCxDPl-wJeONgwcNuwL1HZ-vLWrbCflk7juegArrRetXAIgV6zoCzDeWY_NwtNw6VNmVU0Hugfzr-Lz5vjZKR34_h8"
    const val FP = "29ff33ae7f8e78e865a2b888b3137b9848daaddadacc7d6651ea4f80649bfc35"
    const val TOKEN = "abcdEFGH1234_-xyzabcdEFGH1234"

    val der: ByteArray = requireNotNull(Digest.fromBase64Url(CERT_B64))
    val laptop = PairedLaptop("LAPTOP-1", "192.168.1.83", 8765, FP, der)
    val endpoint = Endpoint(laptop.host, laptop.port, der)
}

/** A clock the test moves by hand; [sleeper] advances it instead of blocking. */
class FakeClock(var now: Long = 1_000_000L) : Clock {
    override fun nowMs() = now
    override fun elapsedMs() = now

    /** Every sleep taken, in order. */
    val sleeps = ArrayList<Long>()

    val sleeper = Sleeper { ms -> sleeps += ms; now += ms }
}

/** A [Transport] that answers from a script and records every request. */
class FakeTransport(private val answer: (Request) -> Exchange) : Transport {
    val requests = ArrayList<Request>()
    val endpoints = ArrayList<Endpoint>()

    override fun exchange(endpoint: Endpoint, request: Request): Exchange {
        requests += request
        endpoints += endpoint
        return answer(request)
    }
}

/** An in-memory [CredentialStore]. */
class FakeStore(var laptop: PairedLaptop? = null, var token: String? = null, var accept: Boolean = true) : CredentialStore {
    override fun credentials(): Credentials? {
        val l = laptop ?: return null
        val t = token ?: return null
        return Credentials.of(l, t)
    }

    override fun save(laptop: PairedLaptop, token: String): Boolean {
        if (!accept) return false
        this.laptop = laptop
        this.token = token
        return true
    }

    override fun updateAddress(host: String, port: Int) {
        laptop = laptop?.at(host, port)
    }
}

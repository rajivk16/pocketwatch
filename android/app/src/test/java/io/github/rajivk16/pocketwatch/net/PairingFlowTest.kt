package io.github.rajivk16.pocketwatch.net

import io.github.rajivk16.pocketwatch.core.Digest
import io.github.rajivk16.pocketwatch.core.JsonReader
import io.github.rajivk16.pocketwatch.model.PairingOffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingFlowTest {
    private val offer = PairingOffer("LAPTOP-1", "192.168.1.83", 8765, Fixtures.FP, 0, Fixtures.der)
    private val nonce = ByteArray(16) { it.toByte() }
    private val nonceText = "AAECAwQFBgcICQoLDA0ODw" // base64url of 00..0f, no padding
    private val laptopNonce = ByteArray(16) { (it + 16).toByte() }
    private val nlText = "EBESExQVFhcYGRobHB0eHw"
    private val goodCode = Sas.code(Fixtures.FP, nonce, laptopNonce)
    private val pairId = "p".repeat(22)
    private val clock = FakeClock()
    private val store = FakeStore()

    private fun flow(t: Transport) = PairingFlow(t, store, clock, clock.sleeper) { nonce.copyOf() }

    private fun body(r: Request) = requireNotNull(JsonReader.parseObject(requireNotNull(r.body)))

    private val helloV3 = Exchange.Response(200, """{"v":3,"name":"LAPTOP-1","fp":"${Fixtures.FP}","paired":0}""")

    /**
     * A v3 laptop: checks the commit on reveal and answers with the code computed from [fp] (its own certificate
     * unless a test makes it lie), then each status poll from [states].
     */
    private fun laptop(
        states: List<String>,
        fp: String = Fixtures.FP,
        hello: Exchange = helloV3,
        reveal: ((Request) -> Exchange)? = null,
    ): FakeTransport {
        var commit: String? = null
        var poll = 0
        return FakeTransport { r ->
            when (r.path) {
                "/hello" -> hello
                "/pair/request" -> {
                    commit = body(r).str("commit")
                    Exchange.Response(202, """{"id":"$pairId","nl":"$nlText","reveal_s":15,"expires_s":90}""")
                }
                "/pair/reveal" -> reveal?.invoke(r) ?: run {
                    val n = requireNotNull(Digest.fromBase64Url(requireNotNull(body(r).str("nonce"))))
                    if (Sas.commit(n) != commit) Exchange.Response(403, """{"error":"reveal does not match the commit"}""")
                    else Exchange.Response(200, """{"code":"${Sas.code(fp, n, laptopNonce)}"}""")
                }
                else -> Exchange.Response(200, states[minOf(poll++, states.lastIndex)])
            }
        }
    }

    @Test fun approvedStoresTheToken() {
        val t = laptop(listOf("""{"state":"pending"}""", """{"state":"approved","token":"${Fixtures.TOKEN}","device_id":"dev-7"}"""))
        var shown: String? = null
        val result = flow(t).run(offer, "Pixel 8", onCode = { shown = it })
        assertEquals(PairingResult.Approved("dev-7"), result)
        assertEquals(goodCode, shown)
        assertEquals(Fixtures.TOKEN, store.token)
        assertEquals(Fixtures.FP, store.laptop?.fingerprint)
        assertEquals("192.168.1.83", store.laptop?.host)
        assertEquals(listOf("/hello", "/pair/request", "/pair/reveal", "/pair/status?id=$pairId"), t.requests.take(4).map { it.path })
        assertTrue(t.endpoints.all { it.certificate.contentEquals(Fixtures.der) }) // every step pinned
        assertEquals(listOf(1000L, 1000L), clock.sleeps)
    }

    @Test fun theRequestCarriesOnlyTheCommitAndTheRevealTheNonce() {
        val t = laptop(listOf("""{"state":"denied"}"""))
        flow(t).run(offer, "Pixel 8")
        val ask = body(t.requests[1])
        assertEquals("Pixel 8", ask.str("device"))
        assertEquals(Digest.sha256Hex(nonce), ask.str("commit"))
        assertNull(ask.str("nonce")) // the secret stays on the phone until the laptop has committed to nl
        assertFalse(t.requests[1].body.orEmpty().contains(nonceText))
        val reveal = body(t.requests[2])
        assertEquals(pairId, reveal.str("id"))
        assertEquals(nonceText, reveal.str("nonce"))
    }

    @Test fun aMismatchedCodeAbortsBeforeShowingOrStoring() {
        // The laptop's reply was computed from another certificate than the one this connection presented.
        var shown = false
        val t = laptop(listOf("""{"state":"approved","token":"${Fixtures.TOKEN}"}"""), fp = "e".repeat(64))
        val result = flow(t).run(offer, "Pixel 8", onCode = { shown = true })
        val theirs = Sas.code("e".repeat(64), nonce, laptopNonce)
        assertEquals(PairingResult.CodeMismatch(goodCode, theirs), result)
        assertFalse(shown)
        assertNull(store.token)
        assertEquals(3, t.requests.size) // never polled
    }

    @Test fun ourCodeComesFromThePinnedCertificateNotTheOffersClaim() {
        // An offer whose fingerprint field disagrees with its certificate: the certificate (what TLS checks) wins.
        val lying = PairingOffer("LAPTOP-1", "192.168.1.83", 8765, "e".repeat(64), 0, Fixtures.der)
        var shown: String? = null
        flow(laptop(listOf("""{"state":"denied"}"""))).run(lying, "P", onCode = { shown = it })
        assertEquals(goodCode, shown)
    }

    @Test fun anOldAgentIsRefusedBeforeAnythingIsSent() {
        for (v in listOf(0, 1, 2)) {
            val t = laptop(listOf("""{"state":"pending"}"""), hello = Exchange.Response(200, """{"v":$v,"name":"X","fp":"${Fixtures.FP}","paired":0}"""))
            assertEquals(PairingResult.AgentOutdated(v), flow(t).run(offer, "P"))
            assertEquals(listOf("/hello"), t.requests.map { it.path })
        }
        val newer = laptop(listOf("""{"state":"denied"}"""), hello = Exchange.Response(200, """{"v":4,"name":"X","fp":"${Fixtures.FP}","paired":0}"""))
        assertEquals(PairingResult.Denied, flow(newer).run(offer, "P"))
    }

    @Test fun helloFailures() {
        val cases = listOf(
            Exchange.Unreachable to PairingResult.Unreachable,
            Exchange.CertMismatch to PairingResult.Unreachable,
            Exchange.Response(429, "{}") to PairingResult.RateLimited,
            Exchange.Response(500, "{}") to PairingResult.Failed(500),
            Exchange.Response(200, "nonsense") to PairingResult.Failed(Reply.MALFORMED),
        )
        for ((hello, expected) in cases) assertEquals("$hello", expected, flow(laptop(listOf("{}"), hello = hello)).run(offer, "P"))
    }

    @Test fun revealFailures() {
        val cases = listOf(
            Exchange.Response(404, "{}") to PairingResult.Expired,
            Exchange.Response(410, "{}") to PairingResult.Expired,
            Exchange.Response(403, "{}") to PairingResult.Failed(403),
            Exchange.Response(409, "{}") to PairingResult.Failed(409),
            Exchange.Response(429, "{}") to PairingResult.RateLimited,
            Exchange.Response(200, """{"code":"12a4"}""") to PairingResult.Failed(Reply.MALFORMED),
            Exchange.Response(200, "{}") to PairingResult.Failed(Reply.MALFORMED),
            Exchange.Unreachable to PairingResult.Unreachable,
        )
        for ((answer, expected) in cases) {
            var shown = false
            val t = laptop(listOf("{}"), reveal = { answer })
            assertEquals("$answer", expected, flow(t).run(offer, "P", onCode = { shown = true }))
            assertFalse(shown)
        }
        assertNull(store.token)
    }

    @Test fun deniedAndExpired() {
        assertEquals(PairingResult.Denied, flow(laptop(listOf("""{"state":"denied"}"""))).run(offer, "P"))
        assertEquals(PairingResult.Expired, flow(laptop(listOf("""{"state":"expired"}"""))).run(offer, "P"))
        assertNull(store.token)
    }

    @Test fun givesUpAfterNinetyFiveSeconds() {
        val result = flow(laptop(listOf("""{"state":"pending"}"""))).run(offer, "P")
        assertEquals(PairingResult.TimedOut, result)
        assertEquals(95, clock.sleeps.size)
        assertTrue(clock.sleeps.all { it == PairingFlow.POLL_MS })
    }

    @Test fun droppedPollsAreRetried() {
        var polls = 0
        val real = laptop(listOf("{}"))
        val t = FakeTransport { r ->
            if (!r.path.startsWith("/pair/status")) real.exchange(Fixtures.endpoint, r)
            else when (polls++) {
                0 -> Exchange.Unreachable
                1 -> Exchange.Response(500, "")
                2 -> Exchange.Response(200, "garbage")
                else -> Exchange.Response(200, """{"state":"approved","token":"${Fixtures.TOKEN}","device_id":"d"}""")
            }
        }
        assertEquals(PairingResult.Approved("d"), flow(t).run(offer, "P"))
    }

    @Test fun cancelStopsPolling() {
        val result = flow(laptop(listOf("""{"state":"pending"}"""))).run(offer, "P", cancelled = { clock.sleeps.size >= 3 })
        assertEquals(PairingResult.Cancelled, result)
    }

    @Test fun cancelBeforeTheRevealNeverOpensTheLaptopsDialog() {
        val t = laptop(listOf("{}"))
        var checks = 0
        val result = flow(t).run(offer, "P", cancelled = { ++checks >= 2 }) // after hello: no; after request: yes
        assertEquals(PairingResult.Cancelled, result)
        assertEquals(listOf("/hello", "/pair/request"), t.requests.map { it.path })
    }

    @Test fun requestFailures() {
        val cases = listOf(
            Exchange.Response(409, "{}") to PairingResult.Busy,
            Exchange.Response(429, "{}") to PairingResult.RateLimited,
            Exchange.Response(500, "{}") to PairingResult.Failed(500),
            Exchange.Response(400, "{}") to PairingResult.Failed(400),
            Exchange.Unreachable to PairingResult.Unreachable,
            Exchange.CertMismatch to PairingResult.Unreachable,
            Exchange.Oversized to PairingResult.Failed(Reply.MALFORMED),
            Exchange.Response(202, """{"id":"short","nl":"$nlText"}""") to PairingResult.Failed(Reply.MALFORMED),
            Exchange.Response(202, """{"id":"$pairId"}""") to PairingResult.Failed(Reply.MALFORMED),
            Exchange.Response(202, """{"id":"$pairId","nl":"short"}""") to PairingResult.Failed(Reply.MALFORMED),
            Exchange.Response(202, """{"id":"$pairId","nl":"${nlText}AAAA"}""") to PairingResult.Failed(Reply.MALFORMED),
            Exchange.Response(202, """{"id":"$pairId","code":"1234"}""") to PairingResult.Failed(Reply.MALFORMED), // a v2 reply
        )
        for ((ex, expected) in cases) {
            val t = FakeTransport { r -> if (r.path == "/hello") helloV3 else ex }
            assertEquals(ex.toString(), expected, flow(t).run(offer, "P"))
            assertTrue(t.requests.none { it.path == "/pair/reveal" })
        }
        assertNull(store.token)
    }

    @Test fun anApprovalWithABadTokenIsRefused() {
        val t = laptop(listOf("""{"state":"approved","token":"bad token"}"""))
        assertEquals(PairingResult.Failed(Reply.MALFORMED), flow(t).run(offer, "P"))
        assertNull(store.token)
    }

    @Test fun aTokenThatCannotBeStoredIsNotReportedAsApproved() {
        store.accept = false
        val t = laptop(listOf("""{"state":"approved","token":"${Fixtures.TOKEN}","device_id":"d"}"""))
        assertEquals(PairingResult.Failed(PairingFlow.STORE_FAILED), flow(t).run(offer, "P"))
    }

    @Test fun realNoncesAreSixteenRandomBytes() {
        val t = laptop(listOf("""{"state":"denied"}"""))
        PairingFlow(t, store, clock, clock.sleeper).run(offer, "P")
        PairingFlow(t, store, clock, clock.sleeper).run(offer, "P")
        val reveals = t.requests.filter { it.path == "/pair/reveal" }.map { requireNotNull(body(it).str("nonce")) }
        assertEquals(2, reveals.size)
        assertTrue(reveals.all { it.length == 22 && !it.contains('=') })
        assertTrue(reveals[0] != reveals[1])
    }

    /**
     * The attack the commitment stops: someone in the middle shows the phone its own certificate A and relays to
     * the real laptop. It must answer the phone's request with some nl_A before the phone reveals n, so it
     * cannot pick nl_A to land on a code it wants; and the code the real laptop shows came from the attacker's
     * own commitment, fixed before it saw the laptop's nl. Here the attacker tries every nl_A it can afford
     * before seeing n: none can be steered to the laptop's code without n, which the phone has only committed.
     */
    @Test fun aMiddlemanCannotSteerThePhonesCodeBeforeTheReveal() {
        val attackerFp = "e".repeat(64)
        val laptopCode = "1234" // whatever the real laptop shows; fixed by the attacker's own commitment
        // The attacker only knows sha256(n) when it must answer: model its best effort as a fixed choice of nl_A
        // made from the commitment alone, then check how often the phone's code lands on the laptop's.
        var hits = 0
        val trials = 2000
        for (i in 0 until trials) {
            val phoneNonce = ByteArray(16) { b -> (i * 31 + b * 7).toByte() }
            val commitSeen = Sas.commit(phoneNonce)
            val nlA = Digest.sha256(commitSeen.toByteArray()).copyOf(16) // any function of what it has seen
            if (Sas.code(attackerFp, phoneNonce, nlA) == laptopCode) hits++
        }
        assertTrue("hits=$hits of $trials (1 in 10^4 expected)", hits <= 3)
    }
}

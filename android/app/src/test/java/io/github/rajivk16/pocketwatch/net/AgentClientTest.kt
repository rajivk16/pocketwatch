package io.github.rajivk16.pocketwatch.net

import io.github.rajivk16.pocketwatch.model.PollOutcome
import io.github.rajivk16.pocketwatch.model.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentClientTest {
    private val store = FakeStore(Fixtures.laptop, Fixtures.TOKEN)
    private val clock = FakeClock()

    private fun client(answer: (Request) -> Exchange) = FakeTransport(answer).let { it to AgentClient(it, store, clock) }

    @Test fun sendsTheTokenToThePairedEndpoint() {
        val (t, c) = client { Exchange.Response(200, """{"cpu":5}""") }
        val stats = requireNotNull(c.stats().valueOrNull())
        assertEquals(5.0, stats.cpu, 0.0)
        assertEquals(clock.now, stats.seenAtMs)
        assertEquals(Fixtures.TOKEN, t.requests.single().token)
        assertEquals("GET", t.requests.single().method)
        assertEquals("/stats", t.requests.single().path)
        assertEquals("192.168.1.83", t.endpoints.single().host)
    }

    @Test fun mapsStatusesAndFailuresToReplies() {
        val table = listOf(
            Exchange.Response(401, "{}") to Reply.Unauthorized,
            Exchange.Response(403, "{}") to Reply.Unauthorized,
            Exchange.Response(429, "{}") to Reply.Locked,
            Exchange.Response(500, "{}") to Reply.Failed(500),
            Exchange.Response(200, "not json") to Reply.Failed(Reply.MALFORMED),
            Exchange.Oversized to Reply.Failed(Reply.MALFORMED),
            Exchange.Unreachable to Reply.Unreachable,
            Exchange.CertMismatch to Reply.CertMismatch,
        )
        for ((ex, expected) in table) assertEquals(ex.toString(), expected, client { ex }.second.stats())
    }

    @Test fun repliesMapToPollOutcomes() {
        assertEquals(PollOutcome.UNAUTHORIZED, Reply.Unauthorized.toOutcome())
        assertEquals(PollOutcome.LOCKED, Reply.Locked.toOutcome())
        assertEquals(PollOutcome.CERT_MISMATCH, Reply.CertMismatch.toOutcome())
        assertEquals(PollOutcome.UNREACHABLE, Reply.Failed(500).toOutcome())
        assertEquals(PollOutcome.OK, Reply.Ok(1).toOutcome())
    }

    @Test fun unpairedSendsNothing() {
        val t = FakeTransport { Exchange.Response(200, "{}") }
        assertEquals(Reply.Unpaired, AgentClient(t, FakeStore(), clock).stats())
        assertTrue(t.requests.isEmpty())
    }

    @Test fun startRunSendsAnEscapedBodyAndRefusesBadIds() {
        val (t, c) = client { Exchange.Response(202, """{"run":{"id":"r1","action":"build","state":"running"}}""") }
        val run = requireNotNull(c.startRun("build").valueOrNull())
        assertTrue(run.running)
        assertEquals("""{"action":"build"}""", t.requests.single().body)
        assertEquals(Reply.Failed(Reply.MALFORMED), c.startRun("../../x"))
        assertEquals(1, t.requests.size)
    }

    @Test fun anEmptyRunBodyMeansNothingRunning() {
        val (_, c) = client { Exchange.Response(200, "{}") }
        assertEquals(Reply.Ok(null), c.currentRun())
        assertEquals(Reply.Failed(Reply.MALFORMED), client { Exchange.Response(200, "oops") }.second.currentRun())
    }

    @Test fun actionsKeepTheirBodyForCaching() {
        val body = """{"actions":[{"id":"build","label":"Build"}]}"""
        val list = requireNotNull(client { Exchange.Response(200, body) }.second.actions().valueOrNull())
        assertEquals("build", list.actions.single().id)
        assertEquals(body, list.body)
    }

    @Test fun devicesAndForget() {
        val (_, c) = client { r ->
            if (r.path == "/devices") Exchange.Response(200, """{"devices":[{"id":"d1","name":"Pixel 8","current":true,"created":1764000000}]}""")
            else Exchange.Response(200, """{"ok":true}""")
        }
        val d = requireNotNull(c.devices().valueOrNull()).single()
        assertEquals("Pixel 8", d.name)
        assertTrue(d.current)
        assertEquals(1_764_000_000L, d.createdS)
        assertNull(d.lastSeenS)
        assertEquals(Reply.Ok(Unit), c.forget(Agent.FORGET_SELF))
        assertEquals(Reply.Failed(Reply.MALFORMED), c.forget("a\"b"))
        assertEquals(Reply.Failed(Reply.MALFORMED), client { Exchange.Response(200, "{}") }.second.forget("d1"))
    }

    @Test fun helloIsUnauthenticated() {
        val t = FakeTransport { Exchange.Response(200, """{"v":2,"name":"LAPTOP","fp":"${Fixtures.FP}","paired":1}""") }
        val hello = requireNotNull(AgentClient.hello(t, Fixtures.endpoint))
        assertEquals(2, hello.version)
        assertEquals(Fixtures.FP, hello.fingerprint)
        assertNull(t.requests.single().token)
        assertNull(AgentClient.hello(FakeTransport { Exchange.Response(200, """{"fp":"short"}""") }, Fixtures.endpoint))
    }

    @Test fun theRouteSelectsTheAddressWithTheSamePinnedCertificate() {
        store.laptop = Fixtures.laptop.withAlternate("100.101.102.103")
        val (t, c) = client { Exchange.Response(200, """{"cpu":5}""") }
        c.route = Route.REMOTE
        assertTrue(c.stats() is Reply.Ok)
        assertTrue(c.actions() is Reply.Ok)
        assertEquals(listOf("100.101.102.103", "100.101.102.103"), t.endpoints.map { it.host })
        assertEquals(Fixtures.laptop.port, t.endpoints.first().port)
        assertTrue(t.endpoints.all { it.certificate.contentEquals(Fixtures.der) })
        c.route = Route.LAN
        c.stats()
        assertEquals("192.168.1.83", t.endpoints.last().host)
    }

    @Test fun theRemoteRouteWithoutAnAlternateSendsNothing() {
        val (t, c) = client { Exchange.Response(200, "{}") }
        c.route = Route.REMOTE
        assertEquals(Reply.Unreachable, c.stats())
        assertNull(c.hello())
        assertTrue(t.requests.isEmpty())
    }

    @Test fun helloFollowsTheRouteAndCarriesAlternates() {
        store.laptop = Fixtures.laptop.withAlternate("100.64.0.1")
        val body = """{"v":3,"name":"L","fp":"${Fixtures.FP}","paired":1,"alt":["100.64.0.1"]}"""
        val (t, c) = client { Exchange.Response(200, body) }
        c.route = Route.REMOTE
        assertEquals(listOf("100.64.0.1"), requireNotNull(c.hello()).alternates)
        assertEquals("100.64.0.1", t.endpoints.single().host)
        assertNull(t.requests.single().token)
    }

    @Test fun credentialsDropAnInvalidOrDuplicateAlternate() {
        assertEquals("100.127.255.254", Credentials.of(Fixtures.laptop.withAlternate("100.127.255.254"), "t").alternate?.host)
        assertEquals("10.0.2.2", Credentials.of(Fixtures.laptop.withAlternate("10.0.2.2"), "t").alternate?.host)
        for (bad in listOf("8.8.8.8", "100.128.0.1", "100.064.0.1", "192.168.1.83", "")) {
            assertNull(bad, Credentials.of(Fixtures.laptop.withAlternate(bad), "t").alternate)
        }
        assertNull(Credentials.of(Fixtures.laptop, "t").endpoint(Route.REMOTE))
        assertEquals("192.168.1.83", Credentials.of(Fixtures.laptop, "t").endpoint(Route.LAN)?.host)
    }

    @Test fun requestsNeverPrintTheirToken() {
        assertTrue(!Request("GET", "/stats", token = "secret-token-value").toString().contains("secret"))
        assertTrue(!Credentials(Fixtures.endpoint, "secret-token-value").toString().contains("secret"))
    }
}

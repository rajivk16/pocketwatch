package io.github.rajivk16.pocketwatch.net

import io.github.rajivk16.pocketwatch.core.Digest
import io.github.rajivk16.pocketwatch.model.LaptopParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressProbeTest {
    private val hello = """{"v":3,"name":"LAPTOP-1","fp":"${Fixtures.FP}","paired":2,"cert":"${Fixtures.CERT_B64}"}"""
    private val transport = FakeTransport { Exchange.Response(200, hello) }
    private val capture = CertificateCapture { _, _ -> Fixtures.der }

    @Test fun findsAnAgentAndPinsWhatTheHandshakeShowed() {
        val r = AddressProbe(transport, capture).probe(" 192.168.1.83 ")
        val offer = (r as ProbeResult.Found).offer
        assertEquals("LAPTOP-1", offer.name)
        assertEquals("192.168.1.83", offer.host)
        assertEquals(AddressProbe.DEFAULT_PORT, offer.port)
        assertEquals(Fixtures.FP, offer.fingerprint)
        assertEquals(2, offer.pairedCount)
        assertTrue(offer.certificate.contentEquals(Fixtures.der))
        // /hello itself went over a connection pinned to the captured certificate.
        assertTrue(transport.endpoints.single().certificate.contentEquals(Fixtures.der))
        assertEquals("/hello", transport.requests.single().path)
        assertNull(transport.requests.single().token)
    }

    @Test fun onlyPrivateAddressesAndUnprivilegedPorts() {
        val p = AddressProbe(transport, capture)
        assertEquals(ProbeResult.BadAddress, p.probe("8.8.8.8"))
        assertEquals(ProbeResult.BadAddress, p.probe("laptop.local"))
        assertEquals(ProbeResult.BadAddress, p.probe("192.168.1.83", 443))
        assertTrue(transport.requests.isEmpty())
    }

    @Test fun noHandshakeIsNoAnswer() {
        assertEquals(ProbeResult.NoAnswer, AddressProbe(transport) { _, _ -> null }.probe("10.0.2.2", 8771))
    }

    @Test fun garbageCertificateIsNotAnAgent() {
        assertEquals(ProbeResult.NotAgent, AddressProbe(transport) { _, _ -> byteArrayOf(1, 2, 3) }.probe("10.0.0.5"))
    }

    @Test fun noHelloIsNotAnAgent() {
        val t = FakeTransport { Exchange.Response(404, "{}") }
        assertEquals(ProbeResult.NotAgent, AddressProbe(t, capture).probe("10.0.0.5"))
        val old = FakeTransport { Exchange.Response(200, """{"v":1,"fp":"${Fixtures.FP}"}""") }
        assertEquals(ProbeResult.NotAgent, AddressProbe(old, capture).probe("10.0.0.5"))
    }

    @Test fun fingerprintMustMatchTheHandshake() {
        val other = "0".repeat(64)
        val t = FakeTransport { Exchange.Response(200, """{"v":3,"name":"X","fp":"$other","paired":0}""") }
        assertEquals(ProbeResult.Mismatch, AddressProbe(t, capture).probe("10.0.0.5"))
    }

    @Test fun announcedCertificateMustMatchTheHandshake() {
        val wrong = Digest.base64Url(byteArrayOf(9, 9, 9))
        val t = FakeTransport { Exchange.Response(200, """{"v":3,"name":"X","fp":"${Fixtures.FP}","paired":0,"cert":"$wrong"}""") }
        assertEquals(ProbeResult.Mismatch, AddressProbe(t, capture).probe("10.0.0.5"))
    }

    @Test fun aV2AgentWithoutTheCertificateIsStillFound() {
        // Found, so the list shows it; pairing with it then ends in "Update the laptop agent" (PairingFlow).
        val t = FakeTransport { Exchange.Response(200, """{"v":2,"name":"","fp":"${Fixtures.FP}","paired":0}""") }
        val offer = (AddressProbe(t, capture).probe("10.0.0.5") as ProbeResult.Found).offer
        assertEquals("Laptop", offer.name)
    }

    @Test fun aV2AgentFoundByAddressIsRefusedByThePairingFlow() {
        val v2 = FakeTransport { Exchange.Response(200, """{"v":2,"name":"OLD","fp":"${Fixtures.FP}","paired":0}""") }
        val offer = (AddressProbe(v2, capture).probe("10.0.0.5") as ProbeResult.Found).offer
        val result = PairingFlow(v2, FakeStore(), FakeClock(), FakeClock().sleeper).run(offer, "P")
        assertEquals(PairingResult.AgentOutdated(2), result)
        assertTrue(v2.requests.none { it.path.startsWith("/pair/") })
    }

    @Test fun helloParsesTheCertificateBounded() {
        assertEquals(Fixtures.CERT_B64, LaptopParser.hello(hello)?.certificate)
        assertNull(LaptopParser.hello("""{"fp":"${Fixtures.FP}","cert":"not base64!"}""")?.certificate)
        assertNull(LaptopParser.hello("""{"fp":"${Fixtures.FP}","cert":"${"A".repeat(4000)}"}""")?.certificate)
        assertNull(LaptopParser.hello("""{"fp":"${Fixtures.FP}"}""")?.certificate)
    }
}

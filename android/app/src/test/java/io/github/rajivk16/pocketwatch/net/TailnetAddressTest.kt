package io.github.rajivk16.pocketwatch.net

import io.github.rajivk16.pocketwatch.model.LaptopParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.security.cert.Certificate
import javax.net.ssl.SSLSession

/** The Tailscale range, alternate addresses from `/hello`, and the pin over a 100.x address. */
class TailnetAddressTest {
    @Test fun tailnetRangeEdges() {
        for (h in listOf("100.64.0.0", "100.64.0.1", "100.100.100.100", "100.127.255.254", "100.127.255.255")) {
            assertTrue(h, LanAddress.isTailnetIpv4(h))
            assertTrue(h, LanAddress.isPrivateIpv4(h))
        }
        for (h in listOf("100.63.255.255", "100.128.0.0", "100.0.0.1", "101.64.0.1", "192.168.1.1", "10.0.0.1")) {
            assertFalse(h, LanAddress.isTailnetIpv4(h))
        }
        assertFalse(LanAddress.isPrivateIpv4("100.63.255.255"))
        assertFalse(LanAddress.isPrivateIpv4("100.128.0.0"))
    }

    @Test fun leadingZerosAndJunkAreRefused() {
        for (h in listOf("100.064.0.1", "100.64.00.1", "0100.64.0.1", "100.64.0.01", "100.64.0", "100.64.0.1.5",
            "100.64.0.256", "100.64.0.1 ", " 100.64.0.1", "100.64.0.-1", "100.64.0.1/10", "fd7a:115c:a1e0::1", "")) {
            assertFalse(h, LanAddress.isTailnetIpv4(h))
        }
    }

    @Test fun alternateTrimsAndAcceptsTailnetOrPrivateOnly() {
        assertEquals("100.101.1.2", LanAddress.alternate("  100.101.1.2\n"))
        assertEquals("192.168.1.83", LanAddress.alternate("192.168.1.83"))
        assertEquals("10.0.2.2", LanAddress.alternate("10.0.2.2"))
        for (bad in listOf("8.8.8.8", "100.128.0.1", "100.064.0.1", "laptop.tailnet.ts.net", "", "   ")) {
            assertNull(bad, LanAddress.alternate(bad))
        }
    }

    @Test fun helloAltIsShapeCheckedAndBounded() {
        val fp = Fixtures.FP
        val h = LaptopParser.hello(
            """{"v":3,"fp":"$fp","alt":["100.64.0.1","100.64.0.1",7,"not-an-ip","100.80.0.2","100.90.0.3"]}""",
        )
        assertEquals(listOf("100.64.0.1", "100.80.0.2"), requireNotNull(h).alternates)
        assertEquals(emptyList<String>(), requireNotNull(LaptopParser.hello("""{"fp":"$fp"}""")).alternates)
        assertEquals(emptyList<String>(), requireNotNull(LaptopParser.hello("""{"fp":"$fp","alt":"100.64.0.1"}""")).alternates)
        val many = (1..50).joinToString(",") { "\"x$it\"" }
        assertEquals(emptyList<String>(), requireNotNull(LaptopParser.hello("""{"fp":"$fp","alt":[$many,"100.64.0.1"]}""")).alternates)
    }

    @Test fun thePinAcceptsTheSameCertificateAtATailscaleAddress() {
        val verifier = PinnedTls.verifier(Fixtures.der)
        val same = session(Fixtures.der)
        // The certificate names 127.0.0.1 and the LAN address only; the check is certificate equality, not the host.
        assertTrue(verifier.verify("100.101.102.103", same))
        assertTrue(verifier.verify("192.168.1.83", same))
        val other = Fixtures.der.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        assertFalse(verifier.verify("100.101.102.103", session(other)))
    }

    /** An [SSLSession] whose peer presented [der] (only `getPeerCertificates` is answered). */
    private fun session(der: ByteArray): SSLSession {
        val cert = object : Certificate("X.509") {
            override fun getEncoded() = der
            override fun verify(key: java.security.PublicKey?) = Unit
            override fun verify(key: java.security.PublicKey?, sigProvider: String?) = Unit
            override fun toString() = "cert"
            override fun getPublicKey(): java.security.PublicKey? = null
        }
        return Proxy.newProxyInstance(SSLSession::class.java.classLoader, arrayOf(SSLSession::class.java)) { _, method, _ ->
            if (method.name == "getPeerCertificates") arrayOf(cert) else null
        } as SSLSession
    }
}

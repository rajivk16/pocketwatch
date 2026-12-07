package io.github.rajivk16.pocketwatch.net

import io.github.rajivk16.pocketwatch.core.Digest
import io.github.rajivk16.pocketwatch.net.Fixtures.CERT_B64
import io.github.rajivk16.pocketwatch.net.Fixtures.FP
import io.github.rajivk16.pocketwatch.net.Fixtures.TOKEN
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingLinkTest {
    private fun link(
        h: String = "192.168.1.83", p: String = "8765", t: String = TOKEN,
        f: String = FP, c: String = CERT_B64, n: String = "LAPTOP-1",
    ) = "pocketwatch://pair?h=$h&p=$p&t=$t&f=$f&c=$c&n=$n"

    @Test fun acceptsAValidLink() {
        val p = requireNotNull(PairingLink.parse(link()))
        assertEquals("192.168.1.83", p.laptop.host)
        assertEquals(8765, p.laptop.port)
        assertEquals("LAPTOP-1", p.laptop.name)
        assertEquals(TOKEN, p.token)
        assertEquals("29FF 33AE 7F8E 78E8", p.laptop.shortFingerprint())
        assertEquals(FP, Digest.sha256Hex(p.laptop.certificate))
    }

    @Test fun aLinkWithoutATokenIsAnOfferToPairNotACredential() {
        // Current agents put no secret in the QR: the phone pairs through the laptop's approval instead.
        val p = requireNotNull(PairingLink.parse("pocketwatch://pair?h=192.168.1.83&p=8765&f=$FP&c=$CERT_B64&n=LAPTOP-1"))
        assertNull(p.token)
        val offer = p.offer()
        assertEquals("192.168.1.83", offer.host)
        assertEquals(8765, offer.port)
        assertEquals(FP, offer.fingerprint)
        assertEquals(FP, Digest.sha256Hex(offer.certificate))
    }

    @Test fun anEmptyTokenIsStillRejected() = assertNull(PairingLink.parse(link(t = "")))

    @Test fun rejectsAPairingWhoseCertificateDoesNotMatchItsFingerprint() {
        assertNull(PairingLink.parse(link(f = "00".repeat(32))))
        val tampered = CERT_B64.substring(0, 60) + (if (CERT_B64[60] == 'A') "B" else "A") + CERT_B64.substring(61)
        assertNull(PairingLink.parse(link(c = tampered)))
    }

    @Test fun rejectsMissingOrJunkCertificates() {
        assertNull(PairingLink.parse("pocketwatch://pair?h=192.168.1.4&p=8765&t=$TOKEN&f=$FP"))
        assertNull(PairingLink.parse(link(c = "A".repeat(150))))
        assertNull(PairingLink.parse(link(c = "short")))
    }

    @Test fun rejectsPublicAndMalformedHosts() {
        for (h in listOf("8.8.8.8", "example.com", "192.168.1.999", "192.168.1", "172.32.0.1", "1.1.1.1"))
            assertNull(h, PairingLink.parse(link(h = h)))
    }

    @Test fun acceptsEveryPrivateRange() {
        for (h in listOf("10.0.0.5", "172.16.4.1", "172.31.255.1", "192.168.0.1", "169.254.3.3", "100.64.1.1", "100.127.9.9"))
            assertTrue(h, LanAddress.isPrivateIpv4(h))
        assertFalse(LanAddress.isPrivateIpv4("100.128.0.1"))
    }

    @Test fun rejectsLeadingZeroOctetsThatSomeResolversReadAsOctal() {
        for (h in listOf("010.1.1.1", "10.01.1.1", "192.168.001.4", "192.168.1.04", "00.0.0.0", "10.0.0.00", "172.016.0.1"))
            assertFalse(h, LanAddress.isPrivateIpv4(h))
        for (h in listOf("10.0.0.0", "10.0.0.1", "192.168.0.10", "192.168.100.200", "172.20.0.0"))
            assertTrue(h, LanAddress.isPrivateIpv4(h))
        assertNull(PairingLink.parse(link(h = "010.0.0.5")))
    }

    @Test fun rejectsBadPortsAndTokens() {
        assertNull(PairingLink.parse(link(p = "80")))
        assertNull(PairingLink.parse(link(p = "70000")))
        assertNull(PairingLink.parse(link(t = "short")))
        assertNull(PairingLink.parse(link(t = "has space and is long enough!!")))
        assertNull(PairingLink.parse(link(f = "zz".repeat(32))))
    }

    @Test fun rejectsOtherSchemesHostsAndBadEscapes() {
        assertNull(PairingLink.parse(link().replace("pocketwatch://pair", "https://pair")))
        assertNull(PairingLink.parse(link().replace("pocketwatch://pair", "pocketwatch://other")))
        assertNull(PairingLink.parse("not a url at all"))
        assertNull(PairingLink.parse(""))
        assertNull(PairingLink.parse(link(n = "%zz")))
    }

    @Test fun oddNamesFallBackToLaptop() {
        assertEquals("Laptop", requireNotNull(PairingLink.parse(link(n = "%3Cscript%3E"))).laptop.name)
    }

    @Test fun trustStoreBuildsFromThePairedCertificate() {
        assertNotNull(PinnedTls.socketFactory(requireNotNull(PairingLink.parse(link())).laptop.certificate))
        assertNull(PinnedTls.socketFactory(byteArrayOf(1, 2, 3)))
    }

    @Test fun neverPrintsTheToken() {
        assertFalse(requireNotNull(PairingLink.parse(link())).toString().contains(TOKEN))
    }
}

package io.github.rajivk16.pocketwatch.net

import io.github.rajivk16.pocketwatch.core.Digest
import io.github.rajivk16.pocketwatch.net.Fixtures.CERT_B64
import io.github.rajivk16.pocketwatch.net.Fixtures.FP
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OfferParserTest {
    /** The chunks exactly as the agent builds them: base64url without padding, 200 characters each. */
    private val chunks: Map<String, String> =
        CERT_B64.chunked(OfferParser.MAX_CHUNK_CHARS).mapIndexed { i, c -> "c$i" to c }.toMap()

    private fun txt(extra: Map<String, String> = emptyMap(), drop: Set<String> = emptySet()): Map<String, ByteArray?> =
        (mapOf("v" to "2", "n" to "LAPTOP-EXAMPLE", "fp" to FP, "p" to "2") + chunks + extra)
            .filterKeys { it !in drop }.mapValues { it.value.toByteArray() }

    @Test fun roundTripsARealCertificate() {
        assertEquals(3, chunks.size) // a P-256 certificate needs a few chunks; make sure the test spans them
        assertArrayEquals(Fixtures.der, OfferParser.assembleCertificate(chunks, FP))
        val offer = requireNotNull(OfferParser.parse("svc", "192.168.1.83", 8765, txt()))
        assertEquals("LAPTOP-EXAMPLE", offer.name)
        assertEquals(FP, offer.fingerprint)
        assertEquals(2, offer.pairedCount)
        assertArrayEquals(Fixtures.der, offer.certificate)
        assertEquals(FP, Digest.sha256Hex(offer.toLaptop().certificate))
    }

    @Test fun rejectsATamperedChunk() {
        val c1 = requireNotNull(chunks["c1"])
        val flipped = c1.replaceRange(10, 11, if (c1[10] == 'A') "B" else "A")
        assertNull(OfferParser.assembleCertificate(chunks + ("c1" to flipped), FP))
        assertNull(OfferParser.parse("svc", "192.168.1.83", 8765, txt(mapOf("c1" to flipped))))
    }

    @Test fun rejectsAWrongFingerprint() {
        assertNull(OfferParser.assembleCertificate(chunks, "0".repeat(64)))
        assertNull(OfferParser.parse("svc", "192.168.1.83", 8765, txt(mapOf("fp" to "ab".repeat(32)))))
        assertNull(OfferParser.parse("svc", "192.168.1.83", 8765, txt(mapOf("fp" to "not-hex"))))
    }

    @Test fun rejectsMissingReorderedAndExtraChunks() {
        assertNull(OfferParser.assembleCertificate(chunks - "c1", FP)) // gap
        assertNull(OfferParser.assembleCertificate(chunks - "c0", FP)) // no start
        assertNull(OfferParser.assembleCertificate(chunks + ("c7" to "AAAA"), FP)) // stray chunk after a gap
        val swapped = chunks + ("c0" to requireNotNull(chunks["c1"])) + ("c1" to requireNotNull(chunks["c0"]))
        assertNull(OfferParser.assembleCertificate(swapped, FP))
        assertNull(OfferParser.assembleCertificate(emptyMap(), FP))
    }

    @Test fun rejectsBadChunkContent() {
        assertNull(OfferParser.assembleCertificate(chunks + ("c0" to "a+b/" + requireNotNull(chunks["c0"]).drop(4)), FP))
        assertNull(OfferParser.assembleCertificate(chunks + ("c2" to ""), FP))
        val tooLong = mapOf("c0" to "A".repeat(OfferParser.MAX_CHUNK_CHARS + 1))
        assertNull(OfferParser.assembleCertificate(tooLong, FP))
        val tooMany = (0..OfferParser.MAX_CHUNKS).associate { "c$it" to "AAAA" }
        assertNull(OfferParser.assembleCertificate(tooMany, FP))
    }

    @Test fun aDigestMatchIsNotEnoughWithoutACertificate() {
        val junk = byteArrayOf(1, 2, 3, 4, 5, 6)
        val junkChunks = mapOf("c0" to Digest.base64Url(junk))
        assertNull(OfferParser.assembleCertificate(junkChunks, Digest.sha256Hex(junk)))
    }

    @Test fun rejectsOtherVersionsAddressesAndPorts() {
        assertNull(OfferParser.parse("svc", "192.168.1.83", 8765, txt(mapOf("v" to "1"))))
        assertNull(OfferParser.parse("svc", "192.168.1.83", 8765, txt(drop = setOf("v"))))
        assertNull(OfferParser.parse("svc", "8.8.8.8", 8765, txt()))
        assertNull(OfferParser.parse("svc", null, 8765, txt()))
        assertNull(OfferParser.parse("svc", "192.168.1.83", 80, txt()))
    }

    @Test fun boundsNameAndCount() {
        val offer = requireNotNull(OfferParser.parse("fallback", "10.0.0.2", 8765, txt(mapOf("n" to "N".repeat(90), "p" to "99999"))))
        assertEquals(40, offer.name.length)
        assertEquals(999, offer.pairedCount)
        val unnamed = requireNotNull(OfferParser.parse("svc-name", "10.0.0.2", 8765, txt(drop = setOf("n", "p"))))
        assertEquals("svc-name", unnamed.name)
        assertEquals(0, unnamed.pairedCount)
    }

    @Test fun refindNeedsOnlyTheFingerprint() {
        val v21 = mapOf<String, ByteArray?>("fp" to FP.toByteArray())
        assertEquals("10.0.0.9", OfferParser.addressIfFingerprint("10.0.0.9", 8765, v21, FP))
        assertNull(OfferParser.addressIfFingerprint("10.0.0.9", 8765, v21, "0".repeat(64)))
        assertNull(OfferParser.addressIfFingerprint("8.8.8.8", 8765, v21, FP))
        assertNull(OfferParser.addressIfFingerprint("10.0.0.9", 8765, mapOf("fp" to null), FP))
    }
}

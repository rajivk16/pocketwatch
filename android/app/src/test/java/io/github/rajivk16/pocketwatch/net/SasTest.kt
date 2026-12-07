package io.github.rajivk16.pocketwatch.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SasTest {
    private val sharedFp = "0123456789abcdef".repeat(4)
    private val sharedN = ByteArray(16) { it.toByte() }
    private val sharedNl = ByteArray(16) { (it + 16).toByte() }

    /** The same vector agent/tests/test_pairing.py asserts (SPEC section 2): both sides compute one code. */
    @Test fun matchesTheSharedVectorWithTheAgent() {
        assertEquals("5091", Sas.code(sharedFp, sharedN, sharedNl))
        assertEquals("be45cb2605bf36bebde684841a28f0fd43c69850a3dce5fedba69928ee3a8991", Sas.commit(sharedN))
    }

    // Further vectors computed independently (bash: printf '%s' "<fp>:<b64url(n)>:<b64url(nl)>" | sha256sum).
    @Test fun matchesTheReferenceVectors() {
        assertEquals("4335", Sas.code("a".repeat(64), ByteArray(16), ByteArray(16) { -1 }))
        assertEquals("0898", Sas.code("0".repeat(64), ByteArray(16) { 9 }, ByteArray(16))) // zero padded
    }

    @Test fun fingerprintCaseDoesNotMatter() {
        assertEquals(Sas.code(sharedFp, sharedN, sharedNl), Sas.code(sharedFp.uppercase(), sharedN, sharedNl))
    }

    @Test fun everyInputChangesTheCode() {
        val base = Sas.code(sharedFp, sharedN, sharedNl)
        assertNotEquals(base, Sas.code("0".repeat(63) + "1", sharedN, sharedNl)) // a different certificate
        assertNotEquals(base, Sas.code(sharedFp, sharedNl, sharedNl))
        assertNotEquals(base, Sas.code(sharedFp, sharedN, sharedN))
        assertNotEquals(base, Sas.code(sharedFp, sharedNl, sharedN)) // the order of the nonces matters
    }

    @Test fun alwaysFourDigits() {
        for (i in 0 until 500) assertTrue(Regex("[0-9]{4}").matches(Sas.code(Fixtures.FP, ByteArray(16) { i.toByte() }, sharedNl)))
    }

    @Test fun commitIsLowercaseHexOfTheRawBytes() {
        assertEquals("374708fff7719dd5979ec875d56cd2286f6d3cf7ec317a3b25632aab28ec37bb", Sas.commit(ByteArray(16)))
    }
}

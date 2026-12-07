package io.github.rajivk16.pocketwatch.data

import io.github.rajivk16.pocketwatch.model.Hello
import io.github.rajivk16.pocketwatch.model.PairedLaptop
import io.github.rajivk16.pocketwatch.model.Route
import io.github.rajivk16.pocketwatch.net.Credentials
import io.github.rajivk16.pocketwatch.net.FakeClock
import io.github.rajivk16.pocketwatch.net.Fixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** An in-memory [PairingPrefs]; counts alternate writes. */
class MapPairingPrefs : PairingPrefs {
    var laptop: PairedLaptop? = null
    var token: String? = null
    var alternateWrites = 0

    override fun laptop() = laptop
    override fun credentials(): Credentials? {
        val l = laptop ?: return null
        return Credentials.of(l, token ?: return null)
    }

    override fun save(laptop: PairedLaptop, token: String): Boolean {
        this.laptop = laptop
        this.token = token
        return true
    }

    override fun setAddress(host: String, port: Int) {
        laptop = laptop?.at(host, port)
    }

    override fun setAlternate(host: String?) {
        alternateWrites++
        laptop = laptop?.withAlternate(host)
    }

    override fun clear() {
        laptop = null
        token = null
    }
}

class PairingStoreTest {
    private val prefs = MapPairingPrefs()
    private val repo = LaptopRepository({ it() }, FakeClock())
    private val store = PairingStore(prefs, repo)

    private fun paired() = assertTrue(store.save(Fixtures.laptop, Fixtures.TOKEN))

    private fun hello(vararg alt: String, fp: String = Fixtures.FP) = Hello(3, "L", fp, 1, alternates = alt.toList())

    @Test fun learnsTheFirstTailscaleAddressIntoPrefsAndRepositoryTogether() {
        paired()
        assertEquals(ALT, store.learn(hello("192.168.1.9", ALT, "100.70.0.1")))
        assertEquals(ALT, prefs.laptop?.alternate)
        assertEquals(ALT, repo.pairedLaptop?.alternate)
        assertEquals(ALT, repo.view().laptop?.alternate)
        assertEquals(ALT, store.credentials()?.endpoint(Route.REMOTE)?.host)
    }

    @Test fun learningTheSameAddressAgainWritesNothing() {
        paired()
        store.learn(hello(ALT))
        store.learn(hello(ALT))
        assertEquals(1, prefs.alternateWrites)
    }

    @Test fun anEmptyOrForeignHelloKeepsTheStoredAddress() {
        paired()
        store.learn(hello(ALT))
        assertEquals(ALT, store.learn(hello()))
        assertEquals(ALT, store.learn(hello("100.70.0.1", fp = "f".repeat(64))))
        assertEquals(ALT, prefs.laptop?.alternate)
    }

    @Test fun onlyTailscaleAddressesAreLearnedFromHello() {
        paired()
        assertNull(store.learn(hello("8.8.8.8", "100.128.0.1", "100.064.0.1", "10.0.0.5")))
        assertNull(prefs.laptop?.alternate)
    }

    @Test fun nothingIsLearnedWhenNotPaired() {
        assertNull(store.learn(hello(ALT)))
        assertFalse(store.setAlternate(ALT))
        assertEquals(0, prefs.alternateWrites)
    }

    @Test fun typedAddressIsValidatedTrimmedAndBlankRemovesIt() {
        paired()
        assertTrue(store.setAlternate(" $ALT "))
        assertEquals(ALT, repo.pairedLaptop?.alternate)
        assertFalse(store.setAlternate("8.8.8.8"))
        assertFalse(store.setAlternate("100.064.1.2"))
        assertEquals(ALT, prefs.laptop?.alternate)
        assertTrue(store.setAlternate("10.0.2.2")) // a private address is allowed when typed (tests, odd setups)
        assertEquals("10.0.2.2", prefs.laptop?.alternate)
        assertTrue(store.setAlternate(""))
        assertNull(prefs.laptop?.alternate)
        assertNull(repo.pairedLaptop?.alternate)
    }

    @Test fun aNewLanAddressKeepsTheAlternate() {
        paired()
        store.setAlternate(ALT)
        store.updateAddress("192.168.1.77", 8765)
        assertEquals("192.168.1.77", repo.pairedLaptop?.host)
        assertEquals(ALT, repo.pairedLaptop?.alternate)
        assertEquals(ALT, prefs.laptop?.alternate)
    }

    @Test fun forgettingDropsEverything() {
        paired()
        store.setAlternate(ALT)
        store.forget()
        assertNull(prefs.laptop)
        assertNull(repo.pairedLaptop)
    }

    private companion object {
        const val ALT = "100.101.102.103"
    }
}

package io.github.rajivk16.pocketwatch.data

import io.github.rajivk16.pocketwatch.model.Hello
import io.github.rajivk16.pocketwatch.model.PairedLaptop
import io.github.rajivk16.pocketwatch.net.CredentialStore
import io.github.rajivk16.pocketwatch.net.Credentials
import io.github.rajivk16.pocketwatch.net.LanAddress

/**
 * The one writer of pairing state. Every change goes to [prefs] (durable) and [repository] (live) together,
 * so they never disagree: a new pairing starts at CONNECTING with no readings, never LIVE.
 */
class PairingStore(private val prefs: PairingPrefs, private val repository: LaptopRepository) : CredentialStore {
    override fun credentials(): Credentials? = prefs.credentials()

    override fun save(laptop: PairedLaptop, token: String): Boolean {
        if (!prefs.save(laptop, token)) return false
        repository.setPaired(laptop)
        return true
    }

    override fun updateAddress(host: String, port: Int) {
        prefs.setAddress(host, port)
        repository.setAddress(host, port)
    }

    /**
     * Stores [text] as the paired laptop's alternate (remote) address, typed by the person on the Laptop tab.
     * Blank removes it. Returns false (and stores nothing) when not paired or when [text] is not a valid
     * private or Tailscale IPv4 address ([LanAddress.alternate]).
     */
    fun setAlternate(text: String): Boolean {
        if (prefs.laptop() == null) return false
        if (text.isBlank()) {
            write(null)
            return true
        }
        val alt = LanAddress.alternate(text) ?: return false
        write(alt)
        return true
    }

    /**
     * Learns the alternate address from a pinned `/hello` of the paired laptop: the first of
     * [Hello.alternates] that is a valid Tailscale address (100.64.0.0/10) and not the main address. Nothing
     * changes when the hello is from another certificate, lists none, or names the address already stored
     * (an empty list never removes one: Tailscale may just be off). Returns the stored alternate, if any.
     */
    fun learn(hello: Hello): String? {
        val laptop = prefs.laptop() ?: return null
        if (hello.fingerprint != laptop.fingerprint) return laptop.alternate
        val alt = hello.alternates.firstOrNull { LanAddress.isTailnetIpv4(it) && it != laptop.host }
            ?: return laptop.alternate
        if (alt != laptop.alternate) write(alt)
        return alt
    }

    /** Forgets the laptop on this phone. */
    fun forget() {
        prefs.clear()
        repository.setPaired(null)
    }

    private fun write(alt: String?) {
        prefs.setAlternate(alt)
        repository.setAlternate(alt)
    }
}

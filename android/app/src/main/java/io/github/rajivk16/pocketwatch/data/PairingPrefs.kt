package io.github.rajivk16.pocketwatch.data

import io.github.rajivk16.pocketwatch.model.PairedLaptop
import io.github.rajivk16.pocketwatch.net.CredentialSource

/**
 * The durable pairing record as [PairingStore] writes it: [Prefs] in the app, a map in tests. Only
 * [PairingStore] calls the writers.
 */
interface PairingPrefs : CredentialSource {
    /** The paired laptop (with its alternate address, when one is stored), or null. */
    fun laptop(): PairedLaptop?

    /** Writes a new pairing, alternate included; false if the token could not be sealed (nothing written then). */
    fun save(laptop: PairedLaptop, token: String): Boolean

    /** Records the laptop's new main (LAN) address. */
    fun setAddress(host: String, port: Int)

    /** Records the laptop's alternate address, or removes it ([host] null). */
    fun setAlternate(host: String?)

    /** Forgets everything. */
    fun clear()
}

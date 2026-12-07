package io.github.rajivk16.pocketwatch.data

import android.content.Context
import io.github.rajivk16.pocketwatch.model.PairedLaptop
import io.github.rajivk16.pocketwatch.net.Credentials
import io.github.rajivk16.pocketwatch.net.LanAddress
import java.util.Base64

/**
 * Pairing details and small caches in private SharedPreferences (excluded from every backup). The token is
 * sealed by [vault]; the rest is not secret. Keys and formats are those of v2.1, so an upgrade keeps the
 * pairing; the alternate (Tailscale) address of 3.1 is one more key. Only [PairingStore] writes the pairing;
 * everything else reads.
 */
class Prefs(context: Context, private val vault: Vault) : PairingPrefs {
    private val sp = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** The decrypted token, so a poll a second does not hit the Keystore. Cleared on every change. */
    @Volatile private var tokenCache: String? = null

    /** The paired laptop, or null if not (fully) paired. A stored alternate that is not valid is ignored. */
    override fun laptop(): PairedLaptop? {
        val host = sp.getString(K_HOST, null)?.takeIf { it.isNotBlank() } ?: return null
        val fp = sp.getString(K_FP, null)?.takeIf { it.isNotBlank() } ?: return null
        val cert = sp.getString(K_CERT, null)?.let(::decode) ?: return null
        val alt = sp.getString(K_ALT, null)?.let(LanAddress::alternate)
        return PairedLaptop(sp.getString(K_NAME, null).orEmpty(), host, sp.getInt(K_PORT, DEFAULT_PORT), fp, cert, alt)
    }

    /** The decrypted token, or null. */
    fun token(): String? {
        tokenCache?.let { return it }
        val opened = sp.getString(K_TOKEN, null)?.let(vault::open)?.takeIf { it.isNotBlank() }
        tokenCache = opened
        return opened
    }

    override fun credentials(): Credentials? {
        val l = laptop() ?: return null
        val t = token() ?: return null
        return Credentials.of(l, t)
    }

    /** Writes a new pairing; false if the token could not be sealed (nothing is written then). */
    override fun save(laptop: PairedLaptop, token: String): Boolean {
        val sealed = vault.seal(token) ?: return false
        val e = sp.edit()
            .putString(K_HOST, laptop.host).putInt(K_PORT, laptop.port).putString(K_FP, laptop.fingerprint)
            .putString(K_NAME, laptop.name).putString(K_CERT, Base64.getEncoder().encodeToString(laptop.certificate))
            .putString(K_TOKEN, sealed).remove(K_ACTIONS)
        val alt = laptop.alternate?.let(LanAddress::alternate)
        if (alt == null) e.remove(K_ALT) else e.putString(K_ALT, alt)
        e.apply()
        tokenCache = token
        return true
    }

    /** Records the laptop's new address. */
    override fun setAddress(host: String, port: Int) = sp.edit().putString(K_HOST, host).putInt(K_PORT, port).apply()

    /** Records the laptop's alternate address (only a valid one; null or invalid removes it). */
    override fun setAlternate(host: String?) {
        val alt = host?.let(LanAddress::alternate)
        val e = sp.edit()
        if (alt == null) e.remove(K_ALT) else e.putString(K_ALT, alt)
        e.apply()
    }

    /** The last `/actions` body, for showing actions before the laptop answers. */
    var actionsJson: String
        get() = sp.getString(K_ACTIONS, null).orEmpty()
        set(value) = sp.edit().putString(K_ACTIONS, value).apply()

    /** Forgets everything. */
    override fun clear() {
        sp.edit().clear().apply()
        tokenCache = null
    }

    private fun decode(b64: String): ByteArray? = try {
        Base64.getDecoder().decode(b64)
    } catch (_: IllegalArgumentException) {
        null
    }

    private companion object {
        const val FILE = "cfg"
        const val K_HOST = "host"
        const val K_PORT = "port"
        const val K_FP = "fp"
        const val K_CERT = "cert"
        const val K_NAME = "name"
        const val K_TOKEN = "token"
        const val K_ACTIONS = "actions"
        const val K_ALT = "alt_host" // 3.1: the laptop's alternate (Tailscale) address
        const val DEFAULT_PORT = 8765
    }
}

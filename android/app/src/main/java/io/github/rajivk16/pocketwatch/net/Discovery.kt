package io.github.rajivk16.pocketwatch.net

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.github.rajivk16.pocketwatch.model.PairingOffer

/**
 * Finds laptops on the local network (mDNS / DNS-SD, SPEC section 2).
 *
 * - [browse]: continuous, for the pairing screen; yields every verified [PairingOffer] in view.
 * - [refind]: one-shot, for the poll loop; finds the paired laptop again by its fingerprint after an IP
 *   change. The connection afterwards is still pinned to the paired certificate, so a stranger's
 *   announcement with a copied fingerprint gets nowhere.
 *
 * Main thread only: call from it, callbacks arrive on it.
 */
class Discovery(context: Context) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var refindBrowser: NsdBrowser? = null
    private var lastRefindAt = Long.MIN_VALUE / 2

    /** A running browse; [stop] it when the screen showing offers goes away. */
    class Browse internal constructor(private val browser: NsdBrowser) {
        /** Stops browsing. Idempotent. */
        fun stop() = browser.stop()
    }

    /** Starts a continuous browse; [onOffers] receives the full current list on every change. */
    fun browse(onOffers: (List<PairingOffer>) -> Unit): Browse {
        val offers = LinkedHashMap<String, PairingOffer>()
        val browser = NsdBrowser(
            app,
            onResolved = { r ->
                val offer = OfferParser.parse(r.serviceName, r.host, r.port, r.txt)
                val changed = if (offer == null) offers.remove(r.serviceName) != null else offers.put(r.serviceName, offer) != offer
                if (changed) onOffers(offers.values.toList())
            },
            onLost = { name -> if (offers.remove(name) != null) onOffers(offers.values.toList()) },
        )
        browser.start()
        return Browse(browser)
    }

    /**
     * Looks for the laptop whose certificate has [fingerprint] for up to [REFIND_WINDOW_MS] and reports its
     * new address once, or calls [onMissed] when the window closes without it. Returns false (and calls
     * neither) if a refind ran within [REFIND_COOLDOWN_MS] or is still running.
     */
    fun refind(fingerprint: String, onMissed: () -> Unit = {}, onFound: (host: String, port: Int) -> Unit): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (refindBrowser != null || now - lastRefindAt < REFIND_COOLDOWN_MS) return false
        lastRefindAt = now
        lateinit var browser: NsdBrowser
        val finish = Runnable {
            browser.stop()
            if (refindBrowser === browser) refindBrowser = null
        }
        val giveUp = Runnable {
            if (refindBrowser !== browser) return@Runnable // already found (or replaced): nothing to give up
            finish.run()
            onMissed()
        }
        browser = NsdBrowser(
            app,
            onResolved = { r ->
                val host = OfferParser.addressIfFingerprint(r.host, r.port, r.txt, fingerprint)
                if (host != null && refindBrowser === browser) {
                    main.removeCallbacks(giveUp)
                    finish.run()
                    onFound(host, r.port)
                }
            },
            onLost = { },
        )
        refindBrowser = browser
        browser.start()
        main.postDelayed(giveUp, REFIND_WINDOW_MS)
        return true
    }

    companion object {
        /** How long a refind listens before giving up. */
        const val REFIND_WINDOW_MS = 12_000L

        /** Minimum gap between refinds, so an unreachable laptop does not keep the radio busy. */
        const val REFIND_COOLDOWN_MS = 20_000L
    }
}

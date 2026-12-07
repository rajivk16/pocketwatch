package io.github.rajivk16.pocketwatch.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper

/**
 * Whether the phone is on Wi-Fi right now, for the screens (the poll loop has its own callback in the service).
 * [start] while a screen is visible, [stop] after; [onChange] is called on the main thread.
 */
class NetworkWatch(context: Context) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var registered = false

    /** True while the default network is Wi-Fi (or Ethernet, which reaches the laptop just as well). */
    @Volatile var onWifi: Boolean = current()
        private set

    /** Told about every change. */
    var onChange: (Boolean) -> Unit = {}

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            post(local(caps))
        }

        override fun onLost(network: Network) {
            post(false)
        }
    }

    /** Starts watching. */
    fun start() {
        if (registered) return
        registered = true
        onWifi = current()
        cm.registerDefaultNetworkCallback(callback)
    }

    /** Stops watching. */
    fun stop() {
        if (!registered) return
        registered = false
        try {
            cm.unregisterNetworkCallback(callback)
        } catch (_: IllegalArgumentException) {
            // already gone
        }
    }

    private fun post(wifi: Boolean) {
        main.post {
            if (wifi != onWifi) {
                onWifi = wifi
                onChange(wifi)
            }
        }
    }

    private fun current(): Boolean = cm.activeNetwork?.let(cm::getNetworkCapabilities)?.let(::local) ?: false

    private fun local(caps: NetworkCapabilities) =
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
}

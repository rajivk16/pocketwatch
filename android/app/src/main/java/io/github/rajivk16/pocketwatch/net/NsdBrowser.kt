package io.github.rajivk16.pocketwatch.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.net.Inet4Address
import java.util.ArrayDeque

/** One resolved announcement, reduced to plain values. */
class Resolved(val serviceName: String, val host: String?, val port: Int, val txt: Map<String, ByteArray?>)

/**
 * Browses `_pocketwatch._tcp` and resolves every service found, hiding which resolve API the platform has.
 * All callbacks ([onResolved], [onLost]) arrive on the main thread; call [start] and [stop] from it too.
 * After [stop] nothing more happens: platform callbacks still in the main queue check that their listener is
 * the current one before they resolve or report anything, so no resolve or info callback outlives the browse.
 */
internal class NsdBrowser(
    context: Context,
    private val onResolved: (Resolved) -> Unit,
    private val onLost: (serviceName: String) -> Unit,
) {
    private val nsd: NsdManager = context.getSystemService(NsdManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val resolver: Resolver =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) InfoCallbackResolver(context) else LegacyResolver()
    private var listener: NsdManager.DiscoveryListener? = null

    /** Starts browsing; a second call while running does nothing. */
    fun start() {
        if (listener != null) return
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                main.post { if (listener === this) listener = null }
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                main.post { if (listener === this) resolver.resolve(serviceInfo) }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                main.post {
                    if (listener === this) {
                        resolver.forget(serviceInfo.serviceName)
                        onLost(serviceInfo.serviceName)
                    }
                }
            }
        }
        listener = l
        try {
            nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, l)
        } catch (_: IllegalArgumentException) {
            listener = null
        }
    }

    /** Stops browsing and every pending resolve. */
    fun stop() {
        val l = listener ?: return
        listener = null
        try {
            nsd.stopServiceDiscovery(l)
        } catch (_: IllegalArgumentException) {
            // already stopped by the platform
        }
        resolver.stopAll()
    }

    /** False once [stop] ran (or before [start]): nothing may be resolved or reported then. */
    private val browsing: Boolean get() = listener != null

    private interface Resolver {
        fun resolve(info: NsdServiceInfo)
        fun forget(serviceName: String)
        fun stopAll()
    }

    /**
     * API 34+: a service-info callback per service. It also reports later address changes, so a laptop that
     * moves to a new IP is seen again without a new browse. Every entry point re-checks the
     * API level so lint can prove each call safe; it is only constructed on API 34+ anyway.
     */
    private inner class InfoCallbackResolver(private val context: Context) : Resolver {
        private val callbacks = HashMap<String, NsdManager.ServiceInfoCallback>()

        override fun resolve(info: NsdServiceInfo) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
            if (!browsing) return
            val name = info.serviceName
            if (callbacks.containsKey(name)) return
            val cb = object : NsdManager.ServiceInfoCallback {
                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                    callbacks.remove(name)
                }

                override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
                    if (!browsing) return
                    val v4 = serviceInfo.hostAddresses.firstOrNull { it is Inet4Address }?.hostAddress
                    onResolved(Resolved(name, v4, serviceInfo.port, serviceInfo.attributes))
                }

                override fun onServiceLost() {
                    if (browsing) onLost(name)
                }
                override fun onServiceInfoCallbackUnregistered() = Unit
            }
            try {
                nsd.registerServiceInfoCallback(info, context.mainExecutor, cb)
                callbacks[name] = cb
            } catch (_: IllegalArgumentException) {
                // the platform refused (e.g. too many callbacks); the service stays unresolved
            }
        }

        override fun forget(serviceName: String) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
            callbacks.remove(serviceName)?.let(::unregister)
        }

        override fun stopAll() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
            callbacks.values.forEach(::unregister)
            callbacks.clear()
        }

        private fun unregister(cb: NsdManager.ServiceInfoCallback) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
            try {
                nsd.unregisterServiceInfoCallback(cb)
            } catch (_: IllegalArgumentException) {
                // already unregistered
            }
        }
    }

    /**
     * Below API 34: `resolveService`, which the platform allows only one at a time, so requests queue.
     * Deprecated on 34+, where [InfoCallbackResolver] is used instead; this class only runs below that.
     */
    private inner class LegacyResolver : Resolver {
        private val queue = ArrayDeque<NsdServiceInfo>()
        private var busy = false
        private var generation = 0

        override fun resolve(info: NsdServiceInfo) {
            if (!browsing) return
            if (queue.none { it.serviceName == info.serviceName }) queue.add(info)
            next()
        }

        override fun forget(serviceName: String) {
            queue.removeAll { it.serviceName == serviceName }
        }

        override fun stopAll() {
            queue.clear()
            generation++ // results of an in-flight resolve are ignored
            busy = false
        }

        private fun next() {
            if (busy) return
            val info = queue.poll() ?: return
            busy = true
            val gen = generation
            fun done(r: Resolved?) {
                main.post {
                    if (gen == generation) {
                        busy = false
                        r?.let(onResolved)
                        next()
                    }
                }
            }
            @Suppress("DEPRECATION") // only reached below API 34, where it is the one resolve API
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = done(null)
                override fun onServiceResolved(serviceInfo: NsdServiceInfo) = done(
                    Resolved(serviceInfo.serviceName, legacyHost(serviceInfo), serviceInfo.port, serviceInfo.attributes)
                )
            })
        }

        @Suppress("DEPRECATION") // NsdServiceInfo.host: the only address accessor below API 34
        private fun legacyHost(info: NsdServiceInfo): String? = (info.host as? Inet4Address)?.hostAddress
    }

    companion object {
        /** The agent's DNS-SD service type. */
        const val SERVICE_TYPE = "_pocketwatch._tcp."
    }
}

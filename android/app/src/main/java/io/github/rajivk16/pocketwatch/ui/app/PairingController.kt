package io.github.rajivk16.pocketwatch.ui.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import io.github.rajivk16.pocketwatch.AppGraph
import io.github.rajivk16.pocketwatch.model.PairingOffer
import io.github.rajivk16.pocketwatch.net.Discovery
import io.github.rajivk16.pocketwatch.net.PairingResult
import io.github.rajivk16.pocketwatch.net.ProbeResult
import io.github.rajivk16.pocketwatch.ui.NetworkWatch
import io.github.rajivk16.pocketwatch.ui.state.PairEffect
import io.github.rajivk16.pocketwatch.ui.state.PairEvent
import io.github.rajivk16.pocketwatch.ui.state.PairingModel
import io.github.rajivk16.pocketwatch.ui.state.Permission
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The pairing screen's Android side: it feeds the pure [PairingModel] with discovery results, Wi-Fi changes and
 * the permission state, and carries out its effects (the blocking [io.github.rajivk16.pocketwatch.net.PairingFlow] on a worker
 * thread, cancelling it, leaving when paired). Every model change is published through [onModel] on the main
 * thread. Nothing secret passes through here: the code is shown, the token goes straight to the vault.
 *
 * Lifecycle: [start]/[pause] follow the screen's visibility and only start and stop looking for laptops. A
 * pairing in flight keeps running while the app is in the background (it is bounded by the laptop's 90 s), so
 * coming back shows its current phase; it is cancelled only by Back/Cancel in the model or by [destroy] (Close,
 * leaving for the app, or the activity going away).
 */
class PairingController(
    private val ctx: Context,
    private val wifi: NetworkWatch,
    private val askPermission: () -> Unit,
    private val onPaired: () -> Unit,
) {
    private val graph = AppGraph.from(ctx)
    private val main = Handler(Looper.getMainLooper())
    private var browse: Discovery.Browse? = null
    private var cancel = AtomicBoolean(false)
    private var running = false
    private var destroyed = false

    /** The current model. */
    var model = PairingModel()
        private set

    /** Told about every change (main thread). */
    var onModel: (PairingModel) -> Unit = {}

    /** A made-up ending for made-up laptops (debug builds); null runs the real flow. */
    var fake: PairingResult? = null

    /** Made-up laptops (debug builds) are paired by pretend, never over the network. */
    private val fakeOffers = HashSet<String>()

    private val slow = Runnable { send(PairEvent.Slow) }

    /** Leaves for the app after the "Paired" poster; kept so [destroy] can take it back. */
    private val leave = Runnable { if (!destroyed) onPaired() }

    /** Starts looking (the screen is visible). */
    fun start() {
        if (running || destroyed) return
        running = true
        wifi.onChange = { send(PairEvent.Wifi(it)) }
        send(PairEvent.Wifi(wifi.onWifi))
        refreshPermission()
    }

    /** Stops looking (the screen is hidden). A pairing in flight carries on; see the class comment. */
    fun pause() {
        running = false
        browse?.stop()
        browse = null
        main.removeCallbacks(slow)
    }

    /** Stops everything for good: looking, the pairing in flight, and every pending callback. */
    fun destroy() {
        pause()
        destroyed = true
        cancel.set(true)
        main.removeCallbacks(leave)
    }

    /** Re-reads the local network permission (after the system dialog or a trip to settings). */
    fun refreshPermission(deniedNow: Boolean = false) {
        val p = when {
            !needsPermission() -> Permission.OK
            ctx.checkSelfPermission(LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED -> Permission.OK
            deniedNow || model.permission == Permission.DENIED -> Permission.DENIED
            else -> Permission.NEEDED
        }
        send(PairEvent.Access(p))
        if (p == Permission.OK && running && browse == null) startBrowse()
    }

    /** The person agreed to the explanation: show the system dialog. */
    fun requestPermission() = askPermission()

    private fun startBrowse() {
        send(PairEvent.Offers(emptyList())) // a fresh look: laptops seen before a pause may have gone since
        browse = graph.discovery.browse { offers -> send(PairEvent.Offers(offers)) }
        main.removeCallbacks(slow)
        main.postDelayed(slow, PairingModel.SLOW_AFTER_MS)
    }

    /** Adds a laptop found another way (made up, in debug builds). */
    fun addFake(offer: PairingOffer) {
        fakeOffers += offer.fingerprint
        send(PairEvent.Manual(offer))
    }

    /**
     * Probes [host] (pair by address, or the debug injector) and adds what answers. [onDone] gets every result,
     * a found laptop included (after it joined the list), so the caller can reset its button either way.
     */
    fun probe(host: String, port: Int, onDone: (ProbeResult) -> Unit) {
        Thread({
            val r = graph.addressProbe.probe(host, port)
            main.post {
                if (destroyed) return@post
                if (r is ProbeResult.Found) send(PairEvent.Manual(r.offer))
                onDone(r)
            }
        }, PROBE_THREAD).start()
    }

    /** Applies [event] and carries out what it asks for. Main thread. */
    fun send(event: PairEvent) {
        if (destroyed) return
        val step = model.on(event)
        model = step.model
        onModel(model)
        when (val e = step.effect) {
            PairEffect.None -> Unit
            is PairEffect.Start -> pair(e.offer)
            PairEffect.Cancel -> cancel.set(true)
            PairEffect.Done -> {
                cancel.set(true) // whatever else was in flight, this phone is paired now
                main.removeCallbacks(leave)
                main.postDelayed(leave, PairingModel.PAIRED_HOLD_MS)
            }
        }
    }

    private fun pair(offer: PairingOffer) {
        val flag = AtomicBoolean(false)
        cancel.set(true)
        cancel = flag
        if (offer.fingerprint in fakeOffers) {
            pretend(flag)
            return
        }
        Thread({
            val result = graph.pairingFlow().run(
                offer,
                deviceName(),
                onCode = { code -> main.post { if (current(flag)) send(PairEvent.Code(code, SystemClock.elapsedRealtime())) } },
                cancelled = { flag.get() },
            )
            // A flow that was cancelled or replaced has nothing more to say, unless it stored a token.
            main.post { if (PairingModel.delivers(result, current(flag))) send(PairEvent.Result(result, offer)) }
        }, PAIR_THREAD).start()
    }

    /** The made-up pairing of debug builds: a code, then [fake] (or nothing, holding on the code). */
    private fun pretend(flag: AtomicBoolean) {
        main.postDelayed({ if (current(flag)) send(PairEvent.Code(FAKE_CODE, SystemClock.elapsedRealtime())) }, FAKE_STEP_MS)
        val end = fake ?: return
        main.postDelayed({ if (current(flag)) send(PairEvent.Result(end)) }, FAKE_STEP_MS * FAKE_STEPS)
    }

    /** True while [flag] belongs to the attempt in flight and it was not cancelled. */
    private fun current(flag: AtomicBoolean) = flag === cancel && !flag.get()

    /** The phone's name as the person set it (Settings, About phone), else its model. */
    private fun deviceName(): String =
        Settings.Global.getString(ctx.contentResolver, Settings.Global.DEVICE_NAME)?.takeIf { it.isNotBlank() } ?: Build.MODEL

    private fun needsPermission() = Build.VERSION.SDK_INT >= LOCAL_NETWORK_SDK

    companion object {
        /** Android 17 puts local network access behind a runtime permission. */
        const val LOCAL_NETWORK_SDK = 37

        /** The permission NSD and LAN connections need from [LOCAL_NETWORK_SDK] on; only used behind that check. */
        @SuppressLint("InlinedApi")
        const val LOCAL_NETWORK = Manifest.permission.ACCESS_LOCAL_NETWORK

        private const val PAIR_THREAD = "pairing"
        private const val PROBE_THREAD = "pair-probe"
        private const val FAKE_CODE = "4821"
        private const val FAKE_STEP_MS = 900L
        private const val FAKE_STEPS = 3
    }
}

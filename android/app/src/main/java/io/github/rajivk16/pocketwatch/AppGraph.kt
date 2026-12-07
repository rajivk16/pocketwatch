package io.github.rajivk16.pocketwatch

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import io.github.rajivk16.pocketwatch.core.Clock
import io.github.rajivk16.pocketwatch.core.Sleeper
import io.github.rajivk16.pocketwatch.data.ConnectionLog
import io.github.rajivk16.pocketwatch.data.AppSettings
import io.github.rajivk16.pocketwatch.data.LaptopRepository
import io.github.rajivk16.pocketwatch.data.PairingStore
import io.github.rajivk16.pocketwatch.data.Prefs
import io.github.rajivk16.pocketwatch.data.Vault
import io.github.rajivk16.pocketwatch.model.ActionsParser
import io.github.rajivk16.pocketwatch.model.Hello
import io.github.rajivk16.pocketwatch.net.ActionList
import io.github.rajivk16.pocketwatch.net.AddressProbe
import io.github.rajivk16.pocketwatch.net.Agent
import io.github.rajivk16.pocketwatch.net.AgentClient
import io.github.rajivk16.pocketwatch.net.Discovery
import io.github.rajivk16.pocketwatch.net.HttpsTransport
import io.github.rajivk16.pocketwatch.net.PairingFlow
import io.github.rajivk16.pocketwatch.service.ActionRunner
import io.github.rajivk16.pocketwatch.theme.Themes
import io.github.rajivk16.pocketwatch.widget.Previews
import io.github.rajivk16.pocketwatch.widget.WidgetRenderer
import io.github.rajivk16.pocketwatch.widget.WidgetUpdater
import io.github.rajivk16.pocketwatch.widget.options.OptionStore
import io.github.rajivk16.pocketwatch.widget.options.PrefsKeyValue

/** The application: owns the one [AppGraph]. */
class PocketwatchApp : Application() {
    /** Created on first use, after the process is up. */
    val graph: AppGraph by lazy { AppGraph(this) }

    override fun onCreate() {
        super.onCreate()
        Themes.load(this)
        // Picker previews (Android 15+), once per install, update or theme; rendering stays off the main thread.
        publishPreviews()
        // A new look: repaint every widget and republish the picker previews.
        Themes.listen {
            graph.widgets.reprintAll()
            publishPreviews()
        }
        night = Themes.systemDark(this)
    }

    private var night = false

    /** Day to night (or back): widgets follow the system, so repaint them. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val now = (newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        if (now != night) {
            night = now
            graph.widgets.reprintAll()
            publishPreviews()
        }
    }

    private fun publishPreviews() {
        Thread({ Previews.publishIfNeeded(this, graph.renderer, graph.clock.nowMs()) }, PREVIEW_THREAD).start()
    }

    private companion object {
        const val PREVIEW_THREAD = "widget-previews"
    }
}

/**
 * The composition root: every long-lived object, created once per process and wired here. No other class
 * holds global state; Android entry points reach the graph through [AppGraph.from].
 */
class AppGraph(context: Context) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    /** Real time. */
    val clock: Clock = Clock.System

    private val prefs = Prefs(app, Vault())
    private val transport = HttpsTransport()

    /** Single source of truth, seeded from what was stored (pairing and the last action list). */
    val repository = LaptopRepository({ block -> main.post(block) }, clock).apply {
        setPaired(prefs.laptop())
        setActions(ActionsParser.actions(prefs.actionsJson))
    }

    /** The only writer of pairing state (QR link, discovery pairing, refind, forget). */
    val pairingStore = PairingStore(prefs, repository)

    /** The authenticated agent API for the paired laptop. Blocking. */
    val agent: Agent = AgentClient(transport, pairingStore, clock)

    /** mDNS browse and refind. Main thread only. */
    val discovery: Discovery by lazy { Discovery(app) }

    /** How the connection is doing, for the Laptop screen's diagnostics. */
    val connectionLog = ConnectionLog()

    /** Pair by address (when mDNS is blocked) and the debug offer injector. Blocking. */
    val addressProbe: AddressProbe by lazy { AddressProbe(transport) }

    /** Starts and follows actions. Blocking. */
    val actionRunner = ActionRunner(agent, repository, clock) { Thread.sleep(it) }

    /** The arm-then-fire rule for action buttons. */
    val actionArm = ActionArm(clock)

    /** Lays out and paints widgets (also for previews in the app). */
    val renderer: WidgetRenderer by lazy { WidgetRenderer(app) }

    /** Per-widget options. */
    val optionStore = OptionStore(PrefsKeyValue(app, OptionStore.FILE))

    /** App-wide switches: haptics and the alerts. */
    val settings = AppSettings(PrefsKeyValue(app, AppSettings.FILE))

    private val finishes = java.util.concurrent.atomic.AtomicInteger(0)

    /** Alert episodes for the whole process: a restarted live service must not announce the same one again. */
    val alertTracker = io.github.rajivk16.pocketwatch.ui.state.AlertTracker()

    /** How many times a Claude session has finished since the process started (Live plays ARRIVAL on a change). */
    val claudeFinishes: Int get() = finishes.get()

    /** The live loop saw a Claude session finish. Any thread. */
    fun claudeFinished() {
        finishes.incrementAndGet()
    }

    /** Prints placed widgets from the repository, paced and gated. */
    val widgets: WidgetUpdater by lazy { WidgetUpdater(app, repository, actionArm, optionStore, renderer, clock) }

    /** A pairing flow for an offer from [discovery]. Blocking; run it on a worker thread. */
    fun pairingFlow(): PairingFlow = PairingFlow(transport, pairingStore, clock, Sleeper { Thread.sleep(it) })

    /**
     * Looks for the paired laptop by mDNS and, if it moved, stores its new address. Main thread only;
     * [onDone] is told whether it was found. False when no search started (not paired, or one ran just now).
     */
    fun refind(onDone: (found: Boolean) -> Unit = {}): Boolean {
        val fp = repository.view().laptop?.fingerprint ?: return false
        val started = discovery.refind(
            fp,
            onMissed = {
                connectionLog.refindEnded(clock.nowMs(), null)
                onDone(false)
            },
        ) { host, port ->
            pairingStore.updateAddress(host, port)
            connectionLog.refindEnded(clock.nowMs(), host, port)
            onDone(true)
        }
        if (started) connectionLog.refindStarted()
        return started
    }

    /**
     * `GET /hello` from the paired laptop over the pinned connection, at the address the poll loop uses now, or
     * null. Learns the laptop's alternate (Tailscale) address from it. Blocking.
     */
    fun hello(): Hello? = agent.hello()?.also { pairingStore.learn(it) }

    /**
     * True when the paired laptop answers `GET /hello` at its stored alternate (remote) address: pinned to its
     * certificate and naming the same fingerprint. Blocking.
     */
    fun remoteAnswers(): Boolean {
        val fp = prefs.laptop()?.fingerprint ?: return false
        val alternate = pairingStore.credentials()?.alternate ?: return false
        return AgentClient.hello(transport, alternate)?.fingerprint == fp
    }

    /** Stores a fresh action list (for offline display) and publishes it. */
    fun onActions(list: ActionList) {
        prefs.actionsJson = list.body
        repository.setActions(list.actions)
    }

    companion object {
        /** The graph of the running app. */
        fun from(ctx: Context): AppGraph = (ctx.applicationContext as PocketwatchApp).graph
    }
}

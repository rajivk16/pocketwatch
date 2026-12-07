package io.github.rajivk16.pocketwatch.data

import io.github.rajivk16.pocketwatch.core.Clock
import io.github.rajivk16.pocketwatch.core.RingBuffer
import io.github.rajivk16.pocketwatch.model.ActionInfo
import io.github.rajivk16.pocketwatch.model.Environment
import io.github.rajivk16.pocketwatch.model.LaptopState
import io.github.rajivk16.pocketwatch.model.LaptopStates
import io.github.rajivk16.pocketwatch.model.PairedLaptop
import io.github.rajivk16.pocketwatch.model.PollOutcome
import io.github.rajivk16.pocketwatch.model.Route
import io.github.rajivk16.pocketwatch.model.Run
import io.github.rajivk16.pocketwatch.model.StateSnapshot
import io.github.rajivk16.pocketwatch.model.Stats
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** The last [LaptopRepository.HISTORY_SIZE] live samples of each series, oldest first (one per live poll). */
data class History(
    val cpu: List<Double> = emptyList(),
    val ram: List<Double> = emptyList(),
    val netDownKbps: List<Double> = emptyList(),
    val netUpKbps: List<Double> = emptyList(),
    /** GPU utilisation; only polls that reported a GPU add a sample. */
    val gpu: List<Double> = emptyList(),
    /** GPU temperature in Celsius; only polls that reported it. */
    val gpuTemp: List<Double> = emptyList(),
    /** GPU board power in watts; only polls that reported it. */
    val gpuPower: List<Double> = emptyList(),
    /** Wi-Fi signal percent; only polls that reported it. */
    val wifi: List<Double> = emptyList(),
)

/** An immutable picture of everything known about the laptop, for one render. */
data class LaptopView(
    val laptop: PairedLaptop?,
    val stats: Stats?,
    val snapshot: StateSnapshot,
    val history: History,
    val actions: List<ActionInfo>,
    val run: Run?,
) {
    /** Shorthand for [StateSnapshot.state]. */
    val state: LaptopState get() = snapshot.state
}

/**
 * The single source of truth about the laptop: pairing, latest [Stats], [LaptopState] with last-live time,
 * history ring buffers, actions and the current run.
 *
 * Thread-safety: every mutation holds one lock and [view] returns an immutable snapshot, so the poll thread,
 * the action thread and the main thread can all use it. Listeners are invoked through [poster] (the main
 * thread in the app) after the lock is released, with the view as of that change.
 *
 * Pure Kotlin: no Android types, so it is unit-tested directly.
 */
class LaptopRepository(private val poster: Poster, private val clock: Clock) {

    /** Delivers listener calls; the app posts to the main thread, tests run inline. */
    fun interface Poster {
        /** Runs [block] soon on the delivery thread. */
        fun post(block: () -> Unit)
    }

    /** Told about every change. */
    fun interface Listener {
        /** Called on the [Poster]'s thread. */
        fun onChanged(view: LaptopView)
    }

    private val lock = Any()
    private val listeners = CopyOnWriteArrayList<Listener>()
    private val interest = AtomicInteger(0)

    private var laptop: PairedLaptop? = null
    private var stats: Stats? = null
    private var snapshot = StateSnapshot.INITIAL
    private var actions: List<ActionInfo> = emptyList()
    private var run: Run? = null
    private val cpu = RingBuffer<Double>(HISTORY_SIZE)
    private val ram = RingBuffer<Double>(HISTORY_SIZE)
    private val netDown = RingBuffer<Double>(HISTORY_SIZE)
    private val netUp = RingBuffer<Double>(HISTORY_SIZE)
    private val gpu = RingBuffer<Double>(HISTORY_SIZE)
    private val gpuTemp = RingBuffer<Double>(HISTORY_SIZE)
    private val gpuPower = RingBuffer<Double>(HISTORY_SIZE)
    private val wifi = RingBuffer<Double>(HISTORY_SIZE)
    private val series = listOf(cpu, ram, netDown, netUp, gpu, gpuTemp, gpuPower, wifi)

    /** The current picture. Cheap: copies at most 8 x [HISTORY_SIZE] doubles. */
    fun view(): LaptopView = synchronized(lock) { viewLocked() }

    /** True when a laptop is paired. */
    val isPaired: Boolean get() = synchronized(lock) { laptop != null }

    /** The paired laptop (with its alternate address), without copying the history like [view] does. */
    val pairedLaptop: PairedLaptop? get() = synchronized(lock) { laptop }

    /** A new pairing (or none): forgets every reading of the previous laptop. */
    fun setPaired(laptop: PairedLaptop?) = mutate {
        this.laptop = laptop
        stats = null
        run = null
        actions = emptyList()
        series.forEach(RingBuffer<Double>::clear)
        snapshot = if (laptop == null) StateSnapshot.INITIAL else StateSnapshot.AFTER_PAIRING
    }

    /** The same laptop at a new address (found again by discovery); keeps everything else. */
    fun setAddress(host: String, port: Int) = mutate { laptop = laptop?.at(host, port) }

    /** The same laptop with another (or no) alternate address; keeps everything else. */
    fun setAlternate(host: String?) = mutate { laptop = laptop?.withAlternate(host) }

    /**
     * Applies one poll step: runs [LaptopStates.next] and, on [PollOutcome.OK] with [stats], keeps the reading
     * and appends history. [outcome] is null when no poll was made (only the environment was checked); [route]
     * is the address that gave it.
     */
    fun applyPoll(env: Environment, outcome: PollOutcome?, stats: Stats? = null, route: Route = Route.LAN) = mutate {
        snapshot = LaptopStates.next(snapshot, env, outcome, clock.nowMs(), route)
        if (outcome == PollOutcome.OK && stats != null) {
            this.stats = stats
            cpu.add(stats.cpu)
            ram.add(stats.ram)
            stats.netDownKbps?.let(netDown::add)
            stats.netUpKbps?.let(netUp::add)
            stats.gpu?.let { g ->
                gpu.add(g.util)
                g.tempC?.let { gpuTemp.add(it.toDouble()) }
                g.powerW?.let(gpuPower::add)
            }
            stats.wifi?.let { wifi.add(it.signalPct.toDouble()) }
        }
    }

    /** The laptop's actions. */
    fun setActions(list: List<ActionInfo>) = mutate { actions = list }

    /** The current or last run. */
    fun setRun(run: Run?) = mutate { this.run = run }

    /** Registers [l]; it is not called with the current view (read [view] for that). */
    fun addListener(l: Listener) {
        listeners.addIfAbsent(l)
    }

    /** Unregisters [l]. */
    fun removeListener(l: Listener) {
        listeners.remove(l)
    }

    /** A visible screen wants live data even with no widget placed. Pair with [releaseInterest]. */
    fun acquireInterest() {
        interest.incrementAndGet()
    }

    /** The screen went away. Never drops below zero. */
    fun releaseInterest() {
        interest.updateAndGet { (it - 1).coerceAtLeast(0) }
    }

    /** True while some screen holds interest. */
    val hasInterest: Boolean get() = interest.get() > 0

    private inline fun mutate(change: () -> Unit) {
        val v = synchronized(lock) {
            change()
            viewLocked()
        }
        if (listeners.isEmpty()) return
        poster.post { for (l in listeners) l.onChanged(v) }
    }

    private fun viewLocked() = LaptopView(
        laptop = laptop,
        stats = stats,
        snapshot = snapshot,
        history = History(
            cpu.snapshot(), ram.snapshot(), netDown.snapshot(), netUp.snapshot(), gpu.snapshot(),
            gpuTemp.snapshot(), gpuPower.snapshot(), wifi.snapshot(),
        ),
        actions = actions,
        run = run,
    )

    companion object {
        /** Two minutes at one sample a second. */
        const val HISTORY_SIZE = 120
    }
}

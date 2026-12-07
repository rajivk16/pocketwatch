package io.github.rajivk16.pocketwatch.model

/** How the phone stands with the laptop right now. Every surface renders each of these honestly. */
enum class LaptopState {
    /** Fresh readings arriving. Never shown without a reading behind it. */
    LIVE,

    /** Paired (or back on Wi-Fi) and waiting for the first answer; nothing is known about the laptop yet. */
    CONNECTING,

    /** Paired and looking (on Wi-Fi, or through the remote address), but the laptop does not answer. */
    OFFLINE,

    /** The phone is not on Wi-Fi and the laptop has no remote address, so the laptop is not looked for. */
    NO_WIFI,

    /** No laptop paired yet. */
    UNPAIRED,

    /** The laptop refused our token: pair again. */
    UNAUTHORIZED,

    /** The laptop rate-limited us after failed attempts; it unlocks by itself. */
    LOCKED,

    /** Something answered with a different certificate: the laptop was reinstalled, or it is not our laptop. */
    CERT_CHANGED,
}

/** What one poll of `/stats` came back with. */
enum class PollOutcome { OK, UNREACHABLE, UNAUTHORIZED, LOCKED, CERT_MISMATCH }

/** Which of the laptop's two addresses a call goes to. */
enum class Route {
    /** The home-network address (found by mDNS or typed when pairing). */
    LAN,

    /** The alternate address, normally the laptop's Tailscale address (100.64.0.0/10), usable from anywhere. */
    REMOTE,
}

/**
 * The conditions a poll happens under. [remote] is true when the laptop has an alternate address, so being off
 * Wi-Fi no longer means "not looked for".
 */
data class Environment(val paired: Boolean, val onWifi: Boolean, val remote: Boolean = false)

/**
 * The state and the last time the laptop was live ([lastLiveMs], phone wall clock), so a surface can say
 * "last seen 4 min ago". [route] is the address that gave the last successful answer.
 */
data class StateSnapshot(val state: LaptopState, val lastLiveMs: Long?, val route: Route = Route.LAN) {
    /** True while live through the alternate (remote) address. */
    val liveRemote: Boolean get() = state == LaptopState.LIVE && route == Route.REMOTE

    /** Milliseconds since the laptop was last live, or null if never (since pairing). */
    fun sinceLiveMs(nowMs: Long): Long? = lastLiveMs?.let { (nowMs - it).coerceAtLeast(0) }

    companion object {
        /** Where a fresh install starts. */
        val INITIAL = StateSnapshot(LaptopState.UNPAIRED, null)

        /** Right after a pairing is stored: waiting for the first answer, never live without one. */
        val AFTER_PAIRING = StateSnapshot(LaptopState.CONNECTING, null)
    }
}

/** The pure state machine behind every status stamp. */
object LaptopStates {
    /**
     * The next snapshot after [prev], given the [env] and the [outcome] of the poll just made (null when no
     * poll was made, for example when only the environment changed).
     *
     * Rules, in order:
     * 1. Not paired is [LaptopState.UNPAIRED] and forgets the last-live time.
     * 2. Off Wi-Fi without an alternate address ([Environment.remote]) is [LaptopState.NO_WIFI]; no poll result
     *    is trusted then. With an alternate, off Wi-Fi is polled like Wi-Fi (through [Route.REMOTE]).
     * 3. A poll result maps to its state; OK also stamps [StateSnapshot.lastLiveMs] with [nowMs] and
     *    [StateSnapshot.route] with the [route] that answered.
     * 4. "Re-pair needed" states ([LaptopState.UNAUTHORIZED], [LaptopState.CERT_CHANGED]) are sticky
     *    against [PollOutcome.UNREACHABLE]: a laptop that refused us and then went to sleep still needs
     *    re-pairing, which is the more useful thing to say. Only another answer replaces them.
     * 5. Without a poll result the state stays, except that coming back from UNPAIRED or NO_WIFI, where the
     *    old state says nothing about the laptop, it is CONNECTING until a poll answers. LIVE is only ever
     *    reached through a successful poll, so a fresh pairing never claims to be live without data.
     */
    fun next(prev: StateSnapshot, env: Environment, outcome: PollOutcome?, nowMs: Long, route: Route = Route.LAN): StateSnapshot {
        if (!env.paired) return StateSnapshot.INITIAL
        if (!env.onWifi && !env.remote) return prev.copy(state = LaptopState.NO_WIFI)
        val state = when (outcome) {
            PollOutcome.OK -> return StateSnapshot(LaptopState.LIVE, nowMs, route)
            PollOutcome.UNAUTHORIZED -> LaptopState.UNAUTHORIZED
            PollOutcome.LOCKED -> LaptopState.LOCKED
            PollOutcome.CERT_MISMATCH -> LaptopState.CERT_CHANGED
            PollOutcome.UNREACHABLE -> if (prev.state in NEEDS_REPAIR) prev.state else LaptopState.OFFLINE
            null -> if (prev.state in UNKNOWN_AFTER) LaptopState.CONNECTING else prev.state
        }
        return prev.copy(state = state)
    }

    /** States that only a new pairing (or a fixed laptop) clears. */
    val NEEDS_REPAIR = setOf(LaptopState.UNAUTHORIZED, LaptopState.CERT_CHANGED)

    private val UNKNOWN_AFTER = setOf(LaptopState.UNPAIRED, LaptopState.NO_WIFI)
}

package io.github.rajivk16.pocketwatch.ui.state

import io.github.rajivk16.pocketwatch.core.Format
import io.github.rajivk16.pocketwatch.data.LaptopView
import io.github.rajivk16.pocketwatch.data.LinkSnapshot
import io.github.rajivk16.pocketwatch.model.Device
import io.github.rajivk16.pocketwatch.model.PollOutcome
import io.github.rajivk16.pocketwatch.model.Route
import io.github.rajivk16.pocketwatch.net.LanAddress

/** How a diagnostics line reads at a glance. */
enum class Health { GOOD, WARN, BAD, NEUTRAL }

/** Which fact a diagnostics line states; the view names it. */
enum class Check { WIFI, ADDRESS, REMOTE_ADDRESS, ROUTE, LAST_ANSWER, LATENCY, LAST_POLL, DISCOVERY }

/** Which address gave the last answer, as the diagnostics block says it. */
enum class RouteNote {
    /** Nothing has answered yet. */
    NONE,

    /** The home-network address. */
    LAN,

    /** The alternate address, a Tailscale one (100.64.0.0/10). */
    TAILSCALE,

    /** The alternate address, some other private address the person typed. */
    REMOTE,
}

/** What the last poll came back with, as the diagnostics block says it. */
enum class PollNote { NONE, OK, NO_ANSWER, REFUSED, LOCKED, OTHER_CERT }

/** What the last rediscovery did. */
enum class FindNote { NEVER, SEARCHING, FOUND, MISSED }

/** One diagnostics line: a [check], its value (already formatted, or null when the view words it) and health. */
data class DiagLine(
    val check: Check,
    val value: String?,
    val health: Health,
    val poll: PollNote = PollNote.NONE,
    val find: FindNote = FindNote.NEVER,
    val route: RouteNote = RouteNote.NONE,
    /** For age lines, the age itself, so the view can say "just now" or "4 min ago". */
    val ageMs: Long? = null,
)

/** The single most useful next step, if something is wrong. */
enum class Advice {
    /** Join the same Wi-Fi as the laptop (or set a remote address). */
    JOIN_WIFI,

    /** Off Wi-Fi with a remote address that does not answer: check Tailscale is on, on both devices. */
    CHECK_TAILSCALE,

    /** The laptop does not answer: wake it, check the agent; "Find laptop again" may help. */
    WAKE_LAPTOP,

    /** The laptop refused this phone or changed its certificate: pair again. */
    REPAIR,

    /** Locked out for a minute after failed attempts. */
    WAIT,

    /** Still connecting; nothing to do yet. */
    PATIENCE,
}

/** The diagnostics block. */
data class Diagnostics(val lines: List<DiagLine>, val advice: Advice?)

/** One paired device as the Laptop tab lists it. */
data class DeviceRow(val id: String, val name: String, val thisPhone: Boolean, val lastSeen: String?)

/** Pure mappings for the Laptop tab. */
object LaptopModels {
    private const val SLOW_MS = 400L
    private const val MS_PER_S = 1000L

    /** The diagnostics for [view] with the phone [onWifi], the poll [link] record, at [nowMs]. */
    fun diagnostics(view: LaptopView, onWifi: Boolean, link: LinkSnapshot, nowMs: Long): Diagnostics {
        val status = Statuses.of(view, nowMs)
        val remote = view.laptop?.alternate
        val lines = buildList {
            // Off Wi-Fi is only bad when there is no remote address to fall back on.
            add(DiagLine(Check.WIFI, null, if (onWifi) Health.GOOD else if (remote != null) Health.NEUTRAL else Health.BAD))
            view.laptop?.let { add(DiagLine(Check.ADDRESS, "${it.host}:${it.port}", Health.NEUTRAL)) }
            view.laptop?.let { add(DiagLine(Check.REMOTE_ADDRESS, remote, Health.NEUTRAL)) }
            link.lastHost?.let { host ->
                val note = routeNote(link.lastRoute, host)
                add(DiagLine(Check.ROUTE, host, if (status.fresh) Health.GOOD else Health.NEUTRAL, route = note))
            }
            val since = view.snapshot.sinceLiveMs(nowMs)
            add(
                DiagLine(
                    Check.LAST_ANSWER, since?.let(Format::age),
                    if (status.fresh) Health.GOOD else if (since == null) Health.NEUTRAL else Health.WARN, ageMs = since,
                ),
            )
            link.lastLatencyMs?.let { add(DiagLine(Check.LATENCY, "$it ms", if (it > SLOW_MS) Health.WARN else Health.GOOD)) }
            val poll = pollNote(link.lastOutcome)
            val pollAge = link.lastPollMs?.let { nowMs - it }
            add(DiagLine(Check.LAST_POLL, pollAge?.let(Format::age), pollHealth(poll), poll = poll, ageMs = pollAge))
            val find = when {
                link.refinding -> FindNote.SEARCHING
                link.refind == null -> FindNote.NEVER
                link.refind.foundAt != null -> FindNote.FOUND
                else -> FindNote.MISSED
            }
            val findValue = link.refind?.foundAt?.takeIf { find == FindNote.FOUND }
            add(DiagLine(Check.DISCOVERY, findValue, if (find == FindNote.MISSED) Health.WARN else Health.NEUTRAL, find = find))
        }
        return Diagnostics(lines, advice(status.kind, onWifi, remote != null))
    }

    /** How the diagnostics name the [route] that answered at [host]. */
    fun routeNote(route: Route?, host: String): RouteNote = when {
        route == null -> RouteNote.NONE
        route == Route.LAN -> RouteNote.LAN
        LanAddress.isTailnetIpv4(host) -> RouteNote.TAILSCALE
        else -> RouteNote.REMOTE
    }

    private fun pollNote(o: PollOutcome?): PollNote = when (o) {
        null -> PollNote.NONE
        PollOutcome.OK -> PollNote.OK
        PollOutcome.UNREACHABLE -> PollNote.NO_ANSWER
        PollOutcome.UNAUTHORIZED -> PollNote.REFUSED
        PollOutcome.LOCKED -> PollNote.LOCKED
        PollOutcome.CERT_MISMATCH -> PollNote.OTHER_CERT
    }

    private fun pollHealth(p: PollNote): Health = when (p) {
        PollNote.NONE -> Health.NEUTRAL
        PollNote.OK -> Health.GOOD
        PollNote.NO_ANSWER, PollNote.LOCKED -> Health.WARN
        PollNote.REFUSED, PollNote.OTHER_CERT -> Health.BAD
    }

    /**
     * The advice for [kind]; being off Wi-Fi outranks everything unless the laptop has a [remote] address, and
     * then a remote address that does not answer is a Tailscale question.
     */
    fun advice(kind: StatusKind, onWifi: Boolean, remote: Boolean = false): Advice? = when {
        !onWifi && remote && kind in setOf(StatusKind.STALE, StatusKind.ASLEEP, StatusKind.CONNECTING) -> Advice.CHECK_TAILSCALE
        !onWifi && !remote && kind != StatusKind.UNPAIRED -> Advice.JOIN_WIFI
        else -> when (kind) {
            StatusKind.LIVE, StatusKind.UNPAIRED -> null
            StatusKind.CONNECTING -> Advice.PATIENCE
            StatusKind.STALE, StatusKind.ASLEEP -> Advice.WAKE_LAPTOP
            StatusKind.OFF_WIFI -> Advice.JOIN_WIFI
            StatusKind.REPAIR -> Advice.REPAIR
            StatusKind.LOCKED -> Advice.WAIT
        }
    }

    /** Device rows: this phone first, then the most recently seen. Ages are from [nowMs] (epoch ms). */
    fun devices(list: List<Device>, nowMs: Long): List<DeviceRow> =
        list.sortedWith(compareByDescending<Device> { it.current }.thenByDescending { it.lastSeenS ?: 0L })
            .map { d -> DeviceRow(d.id, d.name, d.current, d.lastSeenS?.let { Format.age(nowMs - it * MS_PER_S) }) }
}

package io.github.rajivk16.pocketwatch.net

import io.github.rajivk16.pocketwatch.core.Clock
import io.github.rajivk16.pocketwatch.core.Json
import io.github.rajivk16.pocketwatch.core.JsonReader
import io.github.rajivk16.pocketwatch.model.ActionInfo
import io.github.rajivk16.pocketwatch.model.HistorySeries
import io.github.rajivk16.pocketwatch.model.ActionsParser
import io.github.rajivk16.pocketwatch.model.Device
import io.github.rajivk16.pocketwatch.model.Hello
import io.github.rajivk16.pocketwatch.model.LaptopParser
import io.github.rajivk16.pocketwatch.model.Route
import io.github.rajivk16.pocketwatch.model.Run
import io.github.rajivk16.pocketwatch.model.Stats
import io.github.rajivk16.pocketwatch.model.StatsParser

/** The authenticated agent API (SPEC section 2). Blocking calls; use from a worker thread. */
interface Agent {
    /**
     * Which of the laptop's addresses every call goes to. The poll loop points it at the address that answered
     * last ([Route.LAN] by default), so actions and the Laptop tab follow it. Any thread.
     */
    var route: Route

    /** `GET /stats`. */
    fun stats(): Reply<Stats>

    /** `GET /hello` over the pinned connection (no token), or null if nothing usable answered. */
    fun hello(): Hello?

    /** `GET /actions`. The raw body comes along so it can be cached and re-parsed offline. */
    fun actions(): Reply<ActionList>

    /** `POST /run` for [actionId]. Ok carries the run the agent started (or null if it sent none). */
    fun startRun(actionId: String): Reply<Run?>

    /** `GET /run`: the current or last run, if any. */
    fun currentRun(): Reply<Run?>

    /** `POST /cancel`. */
    fun cancelRun(): Reply<Run?>

    /** `GET /devices`. */
    fun devices(): Reply<List<Device>>

    /**
     * `GET /history` (v3.2) for one [series] over [spanS] seconds. One series per call keeps a full day of
     * buckets under the transport's 64 KB cap. An agent without history answers 404 ([Reply.Failed]).
     */
    fun history(series: String, spanS: Int): Reply<HistorySeries> = Reply.Failed(HTTP_NOT_FOUND)

    /** `POST /forget` for [deviceId], or [FORGET_SELF] to unpair this phone. */
    fun forget(deviceId: String): Reply<Unit>

    companion object {
        /** The device id that means "this phone". */
        const val FORGET_SELF = "self"

        /** The series and spans `GET /history` accepts (docs/PROTOCOL.md v3.2). */
        val HISTORY_SERIES = setOf("cpu", "ram", "gpu", "gpu_temp", "cpu_temp", "net_down", "net_up", "battery", "disk_read", "disk_write")
        val HISTORY_SPANS = setOf(600, 3600, 21600, 86400)
        const val HTTP_NOT_FOUND = 404
    }
}

/** Parsed actions plus the body they came from. */
data class ActionList(val actions: List<ActionInfo>, val body: String)

/**
 * The [Agent] over a pinned [Transport], with credentials read fresh on every call (so a re-pair or a
 * re-found address applies at once). Maps every status and failure to a [Reply]; never throws.
 */
class AgentClient(
    private val transport: Transport,
    private val credentials: CredentialSource,
    private val clock: Clock = Clock.System,
) : Agent {
    @Volatile override var route: Route = Route.LAN

    override fun hello(): Hello? {
        val endpoint = credentials.credentials()?.endpoint(route) ?: return null
        return hello(transport, endpoint)
    }

    override fun stats(): Reply<Stats> {
        val t0 = clock.elapsedMs()
        return call(Request("GET", "/stats")) { body ->
            okOrMalformed(StatsParser.parse(body, latencyMs = clock.elapsedMs() - t0, nowMs = clock.nowMs()))
        }
    }

    override fun actions(): Reply<ActionList> =
        call(Request("GET", "/actions")) { body -> Reply.Ok(ActionList(ActionsParser.actions(body), body)) }

    override fun startRun(actionId: String): Reply<Run?> {
        if (!ActionsParser.ACTION_ID.matches(actionId)) return Reply.Failed(Reply.MALFORMED)
        return call(Request("POST", "/run", body = Json.objectOf("action" to actionId)), ::runReply)
    }

    override fun currentRun(): Reply<Run?> = call(Request("GET", "/run"), ::runReply)

    override fun cancelRun(): Reply<Run?> = call(Request("POST", "/cancel", body = "{}"), ::runReply)

    override fun history(series: String, spanS: Int): Reply<HistorySeries> {
        if (series !in Agent.HISTORY_SERIES || spanS !in Agent.HISTORY_SPANS) return Reply.Failed(Reply.MALFORMED)
        return call(Request("GET", "/history?series=$series&span=$spanS")) { okOrMalformed(HistorySeries.parse(it, series)) }
    }

    override fun devices(): Reply<List<Device>> =
        call(Request("GET", "/devices")) { Reply.Ok(LaptopParser.devices(it)) }

    override fun forget(deviceId: String): Reply<Unit> {
        if (!DEVICE_ID.matches(deviceId)) return Reply.Failed(Reply.MALFORMED)
        return call(Request("POST", "/forget", body = Json.objectOf("id" to deviceId))) { body ->
            okOrMalformed(Unit.takeIf { JsonReader.parseObject(body)?.bool("ok") == true })
        }
    }

    /** Sends [request] with our token; [parse] turns a 2xx body into the reply. */
    private fun <T> call(request: Request, parse: (String) -> Reply<T>): Reply<T> {
        val creds = credentials.credentials() ?: return Reply.Unpaired
        val endpoint = creds.endpoint(route) ?: return Reply.Unreachable // no alternate address known
        return when (val ex = transport.exchange(endpoint, request.copy(token = creds.token))) {
            Exchange.Unreachable -> Reply.Unreachable
            Exchange.CertMismatch -> Reply.CertMismatch
            Exchange.Oversized -> Reply.Failed(Reply.MALFORMED)
            is Exchange.Response -> when (ex.status) {
                in HTTP_SUCCESS -> parse(ex.body)
                HTTP_UNAUTHORIZED, HTTP_FORBIDDEN -> Reply.Unauthorized
                HTTP_TOO_MANY -> Reply.Locked
                else -> Reply.Failed(ex.status)
            }
        }
    }

    /** A 2xx run body: the run, or none (a `{}` reply is valid and means "nothing running"). */
    private fun runReply(body: String): Reply<Run?> =
        if (JsonReader.parseObject(body) == null) Reply.Failed(Reply.MALFORMED) else Reply.Ok(ActionsParser.run(body))

    private fun <T : Any> okOrMalformed(value: T?): Reply<T> = value?.let { Reply.Ok(it) } ?: Reply.Failed(Reply.MALFORMED)

    companion object {
        private val HTTP_SUCCESS = 200..299
        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_FORBIDDEN = 403
        private const val HTTP_TOO_MANY = 429
        private val DEVICE_ID = Regex("[A-Za-z0-9_-]{1,64}")

        /** `GET /hello` (unauthenticated) at [endpoint]: who answers there, or null. */
        fun hello(transport: Transport, endpoint: Endpoint): Hello? =
            (transport.exchange(endpoint, Request("GET", "/hello")) as? Exchange.Response)
                ?.takeIf { it.status in HTTP_SUCCESS }
                ?.let { LaptopParser.hello(it.body) }
    }
}

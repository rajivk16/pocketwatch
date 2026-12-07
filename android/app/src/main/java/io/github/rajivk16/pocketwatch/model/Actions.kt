package io.github.rajivk16.pocketwatch.model

import io.github.rajivk16.pocketwatch.core.Json
import io.github.rajivk16.pocketwatch.core.JsonReader
import io.github.rajivk16.pocketwatch.core.Untrusted

/** One allowlisted action the laptop offers (`GET /actions`). [model] is set for AI actions. */
data class ActionInfo(
    val id: String,
    val label: String,
    val desc: String,
    val kind: String,
    val model: String?,
    val minutes: Int,
    /** False when the laptop cannot run it now (a Claude action on a laptop without Claude Code). v3.2+. */
    val available: Boolean = true,
)

/** An action run on the laptop (`POST /run`, `GET /run`, `POST /cancel`). */
data class Run(
    val id: String,
    val action: String,
    val label: String,
    val state: String,
    val output: String,
    val summary: String,
) {
    /** True while the laptop is still working on it. */
    val running: Boolean get() = state == STATE_RUNNING

    /** True when it ended without succeeding. */
    val failed: Boolean get() = state in FAILED_STATES

    companion object {
        const val STATE_RUNNING = "running"
        const val STATE_FAILED = "failed"
        const val STATE_CANCELLED = "cancelled"
        const val STATE_TIMEOUT = "timeout"
        private val FAILED_STATES = setOf(STATE_FAILED, STATE_TIMEOUT, STATE_CANCELLED)
    }
}

/** Bounded parsers for the action endpoints. Never throw. */
object ActionsParser {
    const val MAX_ACTIONS = 12
    const val MAX_LABEL = 30
    const val MAX_DESC = 160
    const val MAX_KIND = 10
    const val MAX_MODEL = 12
    const val MAX_ID = 40
    const val MAX_STATE = 12
    const val MAX_OUTPUT = 3000
    const val MAX_SUMMARY = 160
    private const val MAX_MINUTES = 60

    /** Action ids are what the agent's allowlist allows: lowercase, digits and dashes. */
    val ACTION_ID = Regex("[a-z0-9-]{1,$MAX_ID}")

    /** The `actions` list of a `/actions` body; empty when the body is unusable. */
    fun actions(body: String): List<ActionInfo> {
        val arr = JsonReader.parseObject(body)?.arr("actions") ?: return emptyList()
        return arr.items.asSequence().mapNotNull { it as? Json.Obj }.mapNotNull(::action).take(MAX_ACTIONS).toList()
    }

    private fun action(o: Json.Obj): ActionInfo? {
        val id = o.str("id") ?: return null
        if (!ACTION_ID.matches(id)) return null
        return ActionInfo(
            id = id,
            label = Untrusted.text(o.str("label"), MAX_LABEL).ifEmpty { id.take(MAX_LABEL) },
            desc = Untrusted.text(o.str("desc"), MAX_DESC),
            kind = Untrusted.text(o.str("kind"), MAX_KIND).ifEmpty { "builtin" },
            model = Untrusted.text(o.str("model"), MAX_MODEL).ifEmpty { null },
            minutes = Untrusted.clampInt(o.num("minutes"), 1, MAX_MINUTES) ?: 1,
            available = o.bool("available") ?: true,
        )
    }

    /** The `run` object of a run body, or null when absent or unusable. */
    fun run(body: String): Run? {
        val o = JsonReader.parseObject(body)?.obj("run") ?: return null
        val output = o.str("output").orEmpty()
        return Run(
            id = Untrusted.text(o.str("id"), MAX_ID),
            action = Untrusted.text(o.str("action"), MAX_ID),
            label = Untrusted.text(o.str("label"), MAX_LABEL),
            state = Untrusted.text(o.str("state"), MAX_STATE),
            // Output keeps line breaks and its newest part, which is what a progress view wants.
            output = output.takeLast(MAX_OUTPUT).filter { it == '\n' || !it.isISOControl() },
            summary = Untrusted.text(o.str("summary"), MAX_SUMMARY),
        )
    }
}

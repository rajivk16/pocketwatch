package io.github.rajivk16.pocketwatch.ui.state

import io.github.rajivk16.pocketwatch.data.LaptopView
import io.github.rajivk16.pocketwatch.model.ActionInfo
import io.github.rajivk16.pocketwatch.model.Run

/** What an action's hard-shadow button says and does. */
enum class Trigger {
    /** Tap to arm. */
    READY,

    /** Armed: red, "Tap again to run"; a second tap runs it. */
    ARMED,

    /** Fired; waiting for the laptop to report the run. */
    STARTING,

    /** This action is running now. */
    RUNNING,

    /** Another action is running; one at a time. */
    WAIT,

    /** The laptop is not live, so nothing can start. */
    OFFLINE,

    /** The laptop cannot run this one (it needs Claude Code, which is not installed there). */
    UNAVAILABLE,
}

/** One action row. */
data class ActionRow(val action: ActionInfo, val trigger: Trigger) {
    /** True for actions that start a headless Claude Code run. */
    val ai: Boolean get() = action.model != null
}

/** How a run is doing, reduced from the agent's free-text state. */
enum class RunPhase { RUNNING, DONE, FAILED, CANCELLED, TIMED_OUT }

/** The run panel: the current or last run. */
data class RunPanel(
    val label: String,
    val phase: RunPhase,
    /** The newest non-blank output line, the progress line while running. */
    val progress: String?,
    /** The last few output lines, oldest first. */
    val tail: List<String>,
    /** The agent's one-line summary once it ended. */
    val summary: String?,
) {
    /** Cancel is offered only while running. */
    val cancellable: Boolean get() = phase == RunPhase.RUNNING
}

/** Why the action list is empty. */
enum class ActionsEmpty {
    /** No laptop paired. */
    UNPAIRED,

    /** The laptop has not answered yet, so its list is unknown. */
    WAITING,

    /** The laptop answered and offers nothing (none configured, or an old agent). */
    NONE,
}

/** The Actions tab. */
data class ActionsModel(val rows: List<ActionRow>, val run: RunPanel?, val empty: ActionsEmpty?)

/** Pure mapping from the repository's view and the armed action to [ActionsModel]. */
object ActionsModels {
    /** Output lines kept in the panel. */
    const val TAIL_LINES = 6

    /**
     * The Actions tab for [view], with [armedId] armed (from [io.github.rajivk16.pocketwatch.ActionArm.armed]) and [startingId]
     * fired but not yet reported running by the laptop.
     */
    fun of(view: LaptopView, armedId: String?, nowMs: Long, startingId: String? = null): ActionsModel {
        val status = Statuses.of(view, nowMs)
        val run = view.run?.takeIf { it.id.isNotBlank() }
        val running = run?.takeIf { it.running }
        val rows = view.actions.map { a ->
            val trigger = when {
                running?.action == a.id -> Trigger.RUNNING
                !a.available -> Trigger.UNAVAILABLE
                running != null -> Trigger.WAIT
                startingId == a.id -> Trigger.STARTING
                startingId != null -> Trigger.WAIT
                !status.fresh -> Trigger.OFFLINE
                armedId == a.id -> Trigger.ARMED
                else -> Trigger.READY
            }
            ActionRow(a, trigger)
        }
        val empty = when {
            rows.isNotEmpty() -> null
            view.laptop == null -> ActionsEmpty.UNPAIRED
            view.stats == null -> ActionsEmpty.WAITING
            else -> ActionsEmpty.NONE
        }
        return ActionsModel(rows, run?.let(::panel), empty)
    }

    /** The panel for [run]. */
    fun panel(run: Run): RunPanel {
        val lines = run.output.lines().map { it.trimEnd() }.filter { it.isNotBlank() }
        return RunPanel(
            label = run.label.ifBlank { run.action },
            phase = phase(run.state),
            progress = lines.lastOrNull(),
            tail = lines.takeLast(TAIL_LINES),
            summary = run.summary.ifBlank { null },
        )
    }

    /** The agent's run state as a [RunPhase]; anything unknown that is not running reads as done. */
    fun phase(state: String): RunPhase = when (state) {
        Run.STATE_RUNNING -> RunPhase.RUNNING
        Run.STATE_FAILED -> RunPhase.FAILED
        Run.STATE_CANCELLED -> RunPhase.CANCELLED
        Run.STATE_TIMEOUT -> RunPhase.TIMED_OUT
        else -> RunPhase.DONE
    }
}

package io.github.rajivk16.pocketwatch.ui.state

import io.github.rajivk16.pocketwatch.model.HistorySeries
import io.github.rajivk16.pocketwatch.net.Reply

/** What a detail chart has to draw for a laptop span (1 h to 24 h). */
sealed interface DetailLoad {
    /** Asked, no answer yet. */
    data object Waiting : DetailLoad

    /** A series to draw: from the laptop, possibly [stale] (it stopped answering), or the phone's own buffer. */
    data class Ready(val series: HistorySeries, val stale: Boolean = false) : DetailLoad

    /** An agent without `/history` and no phone buffer for this reading: say so, draw nothing. */
    data object OldAgent : DetailLoad

    /** The laptop did not answer and nothing was shown before. */
    data object NotAnswering : DetailLoad
}

object DetailLoads {
    /**
     * The next state after [reply] when [previous] was on screen: an answer replaces it; a 404 (an agent that
     * keeps no history) falls back to the phone's [buffer]; any other failure keeps what was shown, marked stale,
     * or says the laptop is not answering. Only a 404 ever claims the agent is old.
     */
    fun after(previous: DetailLoad, reply: Reply<HistorySeries>, buffer: List<Double>, nowMs: Long): DetailLoad = when {
        reply is Reply.Ok -> DetailLoad.Ready(reply.value)
        reply is Reply.Failed && reply.status == NOT_FOUND ->
            if (buffer.size > 1) DetailLoad.Ready(HistorySeries.fromBuffer(buffer, nowMs)) else DetailLoad.OldAgent
        previous is DetailLoad.Ready && !previous.series.fromPhone -> previous.copy(stale = true)
        else -> DetailLoad.NotAnswering
    }

    /** How often an open laptop span asks again (so a sleeping laptop shows as stale, and new minutes arrive). */
    const val REFRESH_MS = 30_000L
    private const val NOT_FOUND = 404
}

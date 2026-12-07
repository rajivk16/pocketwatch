package io.github.rajivk16.pocketwatch.widget

import io.github.rajivk16.pocketwatch.widget.kit.DisplayList

/**
 * Decides when widgets are printed. Pure, so the policy is tested without Android:
 * - change detection: a widget is printed only when its composed [DisplayList] differs from the last one
 *   printed for that widget id (the layouts are cheap; bitmaps and RemoteViews are not), so anything the
 *   widget displays (a numeral, a sparkline column, the stamp's angle) triggers a print and nothing else does;
 * - pacing: passes run at most once per [periodMs]; urgent requests (a tap) skip the wait;
 * - screen off: nothing is printed; the next screen-on pass prints whatever changed meanwhile.
 *
 * Thread-safety: confined to the render thread.
 */
class RenderGate(private val periodMs: Long = PERIOD_MS) {
    private val printed = HashMap<Int, Pair<DisplayList, Any?>>()
    private var lastPass = Long.MIN_VALUE / 2

    /** How long to wait (ms) before the next pass may run at [nowMs]; 0 when it may run now. */
    fun delay(nowMs: Long, urgent: Boolean): Long = if (urgent) 0L else (lastPass + periodMs - nowMs).coerceAtLeast(0L)

    /** Records that a pass ran at [nowMs]. */
    fun passed(nowMs: Long) {
        lastPass = nowMs
    }

    /**
     * True if widget [id] should be printed with [dl] in [look] (theme and palette: the same list paints differently
     * in another one, or at night) because either differs from the last print; remembers them.
     */
    fun shouldPrint(id: Int, dl: DisplayList, look: Any? = null): Boolean {
        val now = dl to look
        if (printed[id] == now) return false
        printed[id] = now
        return true
    }

    /** Forgets widget [id], so its next pass prints (resized, reconfigured, re-added). */
    fun invalidate(id: Int) {
        printed.remove(id)
    }

    companion object {
        /** At most one pass a second (SPEC: 1 Hz). */
        const val PERIOD_MS = 1_000L
    }
}

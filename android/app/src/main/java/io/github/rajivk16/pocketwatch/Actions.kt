package io.github.rajivk16.pocketwatch

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import io.github.rajivk16.pocketwatch.service.LiveService

/**
 * Taps on the Actions widget's buttons. The first tap arms an action and a second tap within
 * [ActionArm.ARM_MS] fires it ([ActionArm]), so a pocket cannot start a Claude run.
 */
object Actions {
    private const val REDRAW_MARGIN_MS = 100L

    /** Handles a tap on button [index] of the Actions widget. */
    fun tap(ctx: Context, index: Int) {
        val app = ctx.applicationContext
        val graph = AppGraph.from(app)
        val view = graph.repository.view()
        val action = view.actions.getOrNull(index) ?: return
        if (view.run?.running == true) return
        if (graph.actionArm.tap(action.id)) {
            LiveService.runAction(app, action.id)
        } else {
            // Print again once the arming expires, so the button does not stay red.
            Handler(Looper.getMainLooper()).postDelayed({ graph.widgets.request(urgent = true) }, ActionArm.ARM_MS + REDRAW_MARGIN_MS)
        }
        graph.widgets.request(urgent = true)
    }
}

/** Receives the taps on the Actions widget's buttons. Not exported: only our own widget sends these. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == ACTION_TAP) Actions.tap(ctx, intent.getIntExtra(EXTRA_INDEX, -1))
    }

    companion object {
        const val ACTION_TAP = "io.github.rajivk16.pocketwatch.ACTION_TAP"
        const val EXTRA_INDEX = "index"
    }
}

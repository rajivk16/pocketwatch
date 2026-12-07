package io.github.rajivk16.pocketwatch

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle
import io.github.rajivk16.pocketwatch.service.LiveService

/**
 * A printed widget's provider. Thin: every update (placement, resize, boot, process start) asks the
 * [io.github.rajivk16.pocketwatch.widget.WidgetUpdater] to print the widget from the repository, on its render thread, while
 * the broadcast stays alive ([goAsync]); the live service keeps it current from then on. Which layout a
 * provider prints is looked up in [io.github.rajivk16.pocketwatch.widget.WidgetCatalog].
 *
 * The class names [VitalsWidget], [ClaudeWidget] and [ActionsWidget] are those of v2.1: placed widgets are bound
 * to them, so they never move or change name.
 */
abstract class PrintWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        print(ctx, ids)
        LiveService.start(ctx)
    }

    override fun onAppWidgetOptionsChanged(ctx: Context, mgr: AppWidgetManager, id: Int, newOptions: Bundle) =
        print(ctx, intArrayOf(id))

    override fun onEnabled(ctx: Context) = LiveService.start(ctx)

    override fun onDeleted(ctx: Context, ids: IntArray) {
        val graph = AppGraph.from(ctx)
        graph.optionStore.forget(ids)
        graph.widgets.forget(ids)
    }

    private fun print(ctx: Context, ids: IntArray) {
        val pending = goAsync()
        AppGraph.from(ctx).widgets.printNow(ids) { pending.finish() }
    }
}

/** Vitals (4x2 to 4x3): processor and memory. */
class VitalsWidget : PrintWidget()

/** Vitals XL (4x4): plus cores, processes and network. */
class VitalsXlWidget : PrintWidget()

/** Pulse (2x1 / 1x1): one figure. */
class PulseWidget : PrintWidget()

/** Claude (2x2): working sessions. */
class ClaudeWidget : PrintWidget()

/** Claude sessions (4x2): the session list. */
class ClaudeSessionsWidget : PrintWidget()

/** Network (2x2): download and upload. */
class NetworkWidget : PrintWidget()

/** Power (2x2): battery and uptime. */
class PowerWidget : PrintWidget()

/** Actions (4x2): allowlisted clean-ups. */
class ActionsWidget : PrintWidget()

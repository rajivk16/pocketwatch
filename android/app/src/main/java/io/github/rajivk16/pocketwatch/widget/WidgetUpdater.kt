package io.github.rajivk16.pocketwatch.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import io.github.rajivk16.pocketwatch.ActionArm
import io.github.rajivk16.pocketwatch.core.Clock
import io.github.rajivk16.pocketwatch.data.LaptopRepository
import io.github.rajivk16.pocketwatch.widget.layout.Scene
import io.github.rajivk16.pocketwatch.widget.layout.Sizing
import io.github.rajivk16.pocketwatch.widget.options.OptionStore

/**
 * Prints every placed widget from the repository, on one render thread, paced and gated by [RenderGate]:
 * at most once a second, only widgets whose picture changed, nothing while the screen is off. Providers call
 * [printNow] from `onUpdate`, so a widget is printed again after process death from whatever the repository
 * knows (a poster until the first poll answers).
 *
 * One per process (owned by `AppGraph`); the thread lives as long as the process.
 */
class WidgetUpdater(
    context: Context,
    private val repository: LaptopRepository,
    private val arm: ActionArm,
    private val options: OptionStore,
    private val renderer: WidgetRenderer,
    private val clock: Clock,
) {
    private val app = context.applicationContext
    private val thread = HandlerThread(THREAD).apply { start() }
    private val handler = Handler(thread.looper)
    private val gate = RenderGate() // render thread only
    private val pass = Runnable { print(forced = false) }

    @Volatile private var screenOn = true

    /** Asks for a pass: within a second, or at once when [urgent] (a tap). Safe from any thread. */
    fun request(urgent: Boolean = false) {
        handler.post {
            handler.removeCallbacks(pass)
            handler.postDelayed(pass, gate.delay(clock.elapsedMs(), urgent))
        }
    }

    /** The screen turned on or off. Nothing is printed while it is off; turning on prints what changed. */
    fun screen(on: Boolean) {
        screenOn = on
        if (on) request()
    }

    /** Prints widgets [ids] now (even with the screen off), then calls [done] on the render thread. */
    fun printNow(ids: IntArray, done: () -> Unit = {}) {
        handler.post {
            ids.forEach(gate::invalidate)
            print(forced = true)
            done()
        }
    }

    /** The look changed (theme, day or night, contrast): paints every placed widget again. */
    fun reprintAll() {
        handler.post { print(forced = true) }
    }

    /** Forgets removed widgets. */
    fun forget(ids: IntArray) {
        handler.post { ids.forEach(gate::invalidate) }
    }

    private fun print(forced: Boolean) {
        if (!screenOn && !forced) return
        gate.passed(clock.elapsedMs())
        val mgr = AppWidgetManager.getInstance(app)
        val view = repository.view()
        val armed = arm.armed()
        val now = clock.nowMs()
        val metrics = app.resources.displayMetrics
        val budget = Sizing.budget(metrics.widthPixels, metrics.heightPixels)
        for (entry in WidgetCatalog.entries) for (id in WidgetCatalog.ids(app, mgr, entry)) {
            val frame = WidgetViews.frame(app, mgr, id)
            val scene = Scene(view, options.get(id), armed)
            val look = renderer.lookOf(scene)
            val dl = renderer.compose(entry.kind, scene, frame, now)
            if (!gate.shouldPrint(id, dl, look)) continue
            val art = renderer.bitmap(dl, metrics.density, look, budget)
            mgr.updateAppWidget(id, WidgetViews.build(app, dl, art))
            art.recycle() // the update has been parcelled; the bitmap is ours to free
        }
    }

    private companion object {
        const val THREAD = "widget-render"
    }
}

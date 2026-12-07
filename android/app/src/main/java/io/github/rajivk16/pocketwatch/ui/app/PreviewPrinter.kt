package io.github.rajivk16.pocketwatch.ui.app

import android.graphics.Bitmap
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import io.github.rajivk16.pocketwatch.widget.WidgetRenderer
import io.github.rajivk16.pocketwatch.widget.layout.Frame
import io.github.rajivk16.pocketwatch.widget.layout.Kind
import io.github.rajivk16.pocketwatch.widget.layout.Scene

/**
 * Paints widget previews off the main thread with the real [WidgetRenderer], so the gallery and the sheet show
 * exactly what the home screen will. Requests are keyed: a newer request for the same key replaces one not yet
 * printed, so a fast run of chip taps prints once. Results arrive on the main thread.
 */
class PreviewPrinter(private val renderer: WidgetRenderer) {
    private val thread = HandlerThread(THREAD).apply { start() }
    private val worker = Handler(thread.looper)
    private val main = Handler(Looper.getMainLooper())
    private val pending = HashMap<String, Runnable>()

    /** Prints [kind] for [scene] at [frame], [density] pixels per dp, then calls [done] with the bitmap. */
    fun request(key: String, kind: Kind, scene: Scene, frame: Frame, nowMs: Long, density: Float, done: (Bitmap, String) -> Unit) {
        val job = Runnable {
            synchronized(pending) { pending.remove(key) }
            val dl = renderer.compose(kind, scene, frame, nowMs)
            val bmp = renderer.bitmap(dl, density, renderer.lookOf(scene))
            main.post { done(bmp, dl.description) }
        }
        synchronized(pending) {
            pending.put(key, job)?.let(worker::removeCallbacks)
        }
        worker.post(job)
    }

    /** Stops the thread; pending prints are dropped. */
    fun close() {
        worker.removeCallbacksAndMessages(null)
        thread.quitSafely()
    }

    private companion object {
        const val THREAD = "app-previews"
    }
}

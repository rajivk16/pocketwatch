package io.github.rajivk16.pocketwatch.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.text.format.DateFormat
import io.github.rajivk16.pocketwatch.theme.Palette
import io.github.rajivk16.pocketwatch.theme.ThemeId
import io.github.rajivk16.pocketwatch.theme.Themes
import io.github.rajivk16.pocketwatch.widget.kit.DisplayList
import io.github.rajivk16.pocketwatch.widget.layout.Env
import io.github.rajivk16.pocketwatch.widget.layout.Frame
import io.github.rajivk16.pocketwatch.widget.layout.Kind
import io.github.rajivk16.pocketwatch.widget.layout.Scene
import io.github.rajivk16.pocketwatch.widget.layout.Sizing
import java.util.Date
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/** How one widget paints: its theme, the palette that theme resolves to now, and the letters' roundness. */
data class WidgetLook(val theme: ThemeId, val palette: Palette) {
    /** Google Sans Flex roundness for [theme]. */
    val rond: Float get() = theme.rond
}

/**
 * Composes and paints widgets: the bridge from the pure layouts to bitmaps. One per process (see `AppGraph`);
 * [compose] is thread-safe, [bitmap] serialises on the shared painter.
 *
 * App screens reuse it for previews: `compose(kind, scene, frame, now)` then `bitmap(dl, density, lookOf(scene))`.
 * Text is measured at the roundness of the theme the widget paints in, so a layout fits in every theme.
 */
class WidgetRenderer(context: Context) {
    private val app = context.applicationContext
    private val faces = Faces(app)
    private val measurers = ConcurrentHashMap<Float, PaintMeasurer>()
    private val words = ResWords(app)
    private val painter = Painter(app, faces)

    /** The look a widget with [scene] paints in right now (its own theme or the app's; day or night as the app). */
    fun lookOf(scene: Scene): WidgetLook {
        val id = scene.options.theme.resolve()
        val look = Themes.current
        return WidgetLook(id, Themes.palette(app, id, Themes.dark(app, look), look.contrast))
    }

    /** The widget corner radius: the launcher's on Android 12+, else the default. */
    val radius: Float
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            app.resources.getDimension(android.R.dimen.system_app_widget_background_radius) / app.resources.displayMetrics.density
        } else {
            Env.DEFAULT_RADIUS
        }

    /** The layout environment at [nowMs], measuring at roundness [rond]. */
    fun env(nowMs: Long, rond: Float) = Env(
        measurers.getOrPut(rond) { PaintMeasurer(faces, rond) }, words, nowMs, { ms -> DateFormat.getTimeFormat(app).format(Date(ms)) }, radius,
    )

    /** Lays out [kind] for [scene] at [frame], measured in the scene's theme. */
    fun compose(kind: Kind, scene: Scene, frame: Frame, nowMs: Long): DisplayList =
        kind.compose(scene, frame, env(nowMs, lookOf(scene).rond))

    /** Paints [dl] in [look] into a new bitmap at [density], lowered if needed to stay within [maxPixels]. */
    @Synchronized
    fun bitmap(dl: DisplayList, density: Float, look: WidgetLook, maxPixels: Long = Sizing.MAX_PIXELS): Bitmap {
        val d = Sizing.density(Frame(dl.w, dl.h), density, maxPixels)
        val bmp = Bitmap.createBitmap((dl.w * d).roundToInt().coerceAtLeast(1), (dl.h * d).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        painter.paint(Canvas(bmp), dl, d, look.palette, look.rond)
        return bmp
    }
}

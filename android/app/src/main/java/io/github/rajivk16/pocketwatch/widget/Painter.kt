package io.github.rajivk16.pocketwatch.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import androidx.graphics.shapes.toPath
import io.github.rajivk16.pocketwatch.R
import io.github.rajivk16.pocketwatch.theme.Palette
import io.github.rajivk16.pocketwatch.theme.Silhouette
import io.github.rajivk16.pocketwatch.theme.polygon
import io.github.rajivk16.pocketwatch.widget.kit.Bar
import io.github.rajivk16.pocketwatch.widget.kit.DisplayList
import io.github.rajivk16.pocketwatch.widget.kit.Glyphs
import io.github.rajivk16.pocketwatch.widget.kit.Icon
import io.github.rajivk16.pocketwatch.widget.kit.Line
import io.github.rajivk16.pocketwatch.widget.kit.Outline
import io.github.rajivk16.pocketwatch.widget.kit.Rect
import io.github.rajivk16.pocketwatch.widget.kit.Ring
import io.github.rajivk16.pocketwatch.widget.kit.Shape
import io.github.rajivk16.pocketwatch.widget.kit.Spark
import io.github.rajivk16.pocketwatch.widget.kit.Sym
import io.github.rajivk16.pocketwatch.widget.kit.TextMeasurer
import io.github.rajivk16.pocketwatch.widget.kit.Tint
import io.github.rajivk16.pocketwatch.widget.kit.Type
import java.util.EnumMap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Google Sans Flex and Google Sans Code, loaded once. */
class Faces(context: Context) {
    /** The variable sans: every widget word and figure. */
    val flex: Typeface = context.resources.getFont(R.font.gsflex)

    /** The mono: run output. */
    val code: Typeface = context.resources.getFont(R.font.gscode)
}

/**
 * Text paint for a widget [Type] at roundness [rond]: the variable axes (weight, width, optical size, roundness)
 * and tabular figures. Shared by the measurer and the painter so a run measures as it paints.
 */
internal object TextPaints {
    private const val MIN_OPSZ = 10f
    private const val MAX_OPSZ = 72f

    fun configure(p: Paint, faces: Faces, type: Type, rond: Float, scale: Float) {
        p.typeface = if (type.mono) faces.code else faces.flex
        p.textSize = type.size * scale
        p.letterSpacing = type.tracking
        p.fontFeatureSettings = "'tnum' 1"
        p.fontVariationSettings = if (type.mono) {
            "'wght' ${type.weight}"
        } else {
            "'wght' ${type.weight}, 'wdth' ${type.width}, 'opsz' ${type.size.coerceIn(MIN_OPSZ, MAX_OPSZ)}, 'ROND' $rond"
        }
    }
}

/** Measures with Android's text engine in the widget faces at roundness [rond]. Thread-safe. */
class PaintMeasurer(private val faces: Faces, private val rond: Float) : TextMeasurer {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cache = HashMap<Pair<String, Type>, Float>()

    @Synchronized
    override fun width(text: String, type: Type): Float = cache.getOrPut(text to type) {
        if (cache.size > CACHE) cache.clear()
        TextPaints.configure(paint, faces, type, rond, 1f)
        paint.measureText(text)
    }

    private companion object {
        const val CACHE = 2000
    }
}

/**
 * Turns any widget [DisplayList] into pixels on an Android canvas, in a [Palette]. The only place widgets meet
 * Android graphics. Not thread-safe (one per renderer, which serialises on it).
 */
class Painter(private val context: Context, private val faces: Faces) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val path = Path()
    private val matrix = Matrix()
    private val rect = RectF()
    private val shapes = EnumMap<Silhouette, Path>(Silhouette::class.java)
    private val icons = EnumMap<Sym, Drawable>(Sym::class.java)

    /** Paints [dl] onto [canvas] at [density] pixels per dp, in [palette] with letters of roundness [rond]. */
    fun paint(canvas: Canvas, dl: DisplayList, density: Float, palette: Palette, rond: Float) {
        canvas.drawColor(Color.TRANSPARENT)
        canvas.save()
        canvas.scale(density, density)
        fill.shader = null
        fill.color = color(palette, dl.card)
        rect.set(0f, 0f, dl.w, dl.h)
        canvas.drawRoundRect(rect, dl.radius, dl.radius, fill)
        for (e in dl.elements) for (p in e.prims) {
            when (p) {
                is Rect -> rect(canvas, p, palette)
                is Outline -> outline(canvas, p, palette)
                is Shape -> shape(canvas, p, palette)
                is Ring -> ring(canvas, p, palette)
                is Bar -> bar(canvas, p, palette)
                is Spark -> spark(canvas, p, palette)
                is Line -> line(canvas, p, palette)
                is Icon -> icon(canvas, p, palette, density)
                is Glyphs -> glyphs(canvas, p, palette, rond, density)
            }
        }
        canvas.restore()
    }

    private fun color(palette: Palette, t: Tint): Int {
        val c = palette[t.role]
        if (t.alpha >= 1f) return c
        val a = (Color.alpha(c) * t.alpha.coerceIn(0f, 1f)).roundToInt()
        return (c and RGB) or (a shl ALPHA_SHIFT)
    }

    private fun rect(canvas: Canvas, p: Rect, palette: Palette) {
        fill.shader = null
        fill.color = color(palette, p.tint)
        val r = min(p.radius, min(p.box.w, p.box.h) / 2f)
        rect.set(p.box.l, p.box.t, p.box.r, p.box.b)
        canvas.drawRoundRect(rect, r, r, fill)
    }

    private fun outline(canvas: Canvas, p: Outline, palette: Palette) {
        stroke.color = color(palette, p.tint)
        stroke.strokeWidth = p.width
        val r = min(p.radius, min(p.box.w, p.box.h) / 2f)
        rect.set(p.box.l + p.width / 2f, p.box.t + p.width / 2f, p.box.r - p.width / 2f, p.box.b - p.width / 2f)
        canvas.drawRoundRect(rect, r, r, stroke)
    }

    /** The shape library's polygon, fitted into its box (aspect kept, centred) and turned about the centre. */
    private fun shape(canvas: Canvas, p: Shape, palette: Palette) {
        val unit = shapes.getOrPut(p.silhouette) { p.silhouette.polygon.toPath(Path()) }
        val b = RectF().also { unit.computeBounds(it, true) }
        val s = min(p.box.w / b.width(), p.box.h / b.height())
        matrix.reset()
        matrix.postTranslate(-b.centerX(), -b.centerY())
        matrix.postScale(s, s)
        if (p.rotation != 0f) matrix.postRotate(p.rotation)
        matrix.postTranslate(p.box.cx, p.box.cy)
        path.reset()
        unit.transform(matrix, path)
        fill.shader = null
        fill.color = color(palette, p.tint)
        canvas.drawPath(path, fill)
    }

    /**
     * M3 circular progress: the active arc from 12 o'clock, a gap, the track; round caps. Wavy rings draw the active
     * arc as a sine around the radius.
     */
    private fun ring(canvas: Canvas, p: Ring, palette: Palette) {
        stroke.strokeWidth = p.stroke
        val f = p.fraction.coerceIn(0f, 1f)
        rect.set(p.cx - p.radius, p.cy - p.radius, p.cx + p.radius, p.cy + p.radius)
        // The gap between active arc and track, in degrees: the stroke's round caps plus 4 dp (M3 track gap).
        val gap = ((p.stroke + TRACK_GAP) / (2f * PI.toFloat() * p.radius) * FULL).coerceAtMost(MAX_GAP)
        val sweep = f * FULL
        if (f < 1f) {
            stroke.color = color(palette, p.track)
            if (f <= 0f) canvas.drawArc(rect, 0f, FULL, false, stroke)
            else if (FULL - sweep - 2 * gap > 0f) canvas.drawArc(rect, START + sweep + gap, FULL - sweep - 2 * gap, false, stroke)
        }
        if (f <= 0f) return
        stroke.color = color(palette, p.tint)
        if (!p.wavy) {
            canvas.drawArc(rect, START, max(sweep, MIN_SWEEP), false, stroke)
            return
        }
        path.reset()
        val waves = max(4, (2 * PI * p.radius / WAVELENGTH).roundToInt())
        val steps = max(12, (sweep / 2f).roundToInt())
        for (i in 0..steps) {
            val a = Math.toRadians((START + sweep * i / steps).toDouble())
            val r = p.radius + WAVE_AMP * sin(a * waves).toFloat()
            val x = p.cx + r * cos(a).toFloat()
            val y = p.cy + r * sin(a).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        canvas.drawPath(path, stroke)
    }

    /** M3 linear progress: the active part (straight or a wave), a gap, the track, and the stop dot at its end. */
    private fun bar(canvas: Canvas, p: Bar, palette: Palette) {
        val h = p.box.h
        val cy = p.box.cy
        val f = p.fraction.coerceIn(0f, 1f)
        val end = p.box.l + h / 2f + (p.box.w - h) * f
        stroke.strokeWidth = h * if (p.wavy) WAVE_STROKE else 1f
        if (f < 1f) {
            stroke.color = color(palette, p.track)
            val trackStart = if (f <= 0f) p.box.l + h / 2f else end + h + TRACK_GAP
            if (trackStart < p.box.r - h / 2f) canvas.drawLine(trackStart, cy, p.box.r - h / 2f, cy, stroke.apply { strokeWidth = h })
            // The stop indicator (M3): a dot at the track's end in the active colour.
            fill.shader = null
            fill.color = color(palette, p.tint)
            canvas.drawCircle(p.box.r - h / 2f, cy, h * STOP_DOT, fill)
        }
        if (f <= 0f) return
        stroke.color = color(palette, p.tint)
        stroke.strokeWidth = h * if (p.wavy) WAVE_STROKE else 1f
        if (!p.wavy) {
            canvas.drawLine(p.box.l + h / 2f, cy, max(end, p.box.l + h / 2f + MIN_LEN), cy, stroke)
            return
        }
        path.reset()
        val amp = h * WAVE_BAR_AMP
        val start = p.box.l + h / 2f
        val n = max(8, ((end - start) / 1.5f).roundToInt())
        for (i in 0..n) {
            val x = start + (end - start) * i / n
            val y = cy + amp * sin(((x - start) / WAVELENGTH + p.phase) * 2 * PI).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        canvas.drawPath(path, stroke)
    }

    /** A smooth curve (Catmull-Rom through the points) with a fading fill under it and a dot on the newest value. */
    private fun spark(canvas: Canvas, p: Spark, palette: Palette) {
        val v = p.values
        if (v.size < 2) return
        val inset = p.stroke
        val top = p.box.t + inset
        val bottom = p.box.b - inset / 2f
        val left = p.box.l + inset / 2f
        val right = p.box.r - inset * if (p.dot) 1.6f else 0.5f
        val dx = (right - left) / (v.size - 1)
        fun x(i: Int) = left + dx * i
        fun y(i: Int) = bottom - (bottom - top) * v[i.coerceIn(0, v.size - 1)]
        path.reset()
        path.moveTo(x(0), y(0))
        for (i in 0 until v.size - 1) {
            val c1x = x(i) + (x(i + 1) - x(i - 1).coerceAtLeast(left)) / SMOOTH
            val c1y = y(i) + (y(i + 1) - y(i - 1)) / SMOOTH
            val c2x = x(i + 1) - (x((i + 2).coerceAtMost(v.size - 1)) - x(i)) / SMOOTH
            val c2y = y(i + 1) - (y(i + 2) - y(i)) / SMOOTH
            path.cubicTo(c1x, c1y.coerceIn(top, bottom), c2x, c2y.coerceIn(top, bottom), x(i + 1), y(i + 1))
        }
        val line = color(palette, p.tint)
        p.fill?.let { t ->
            val area = Path(path).apply {
                lineTo(x(v.size - 1), p.box.b)
                lineTo(x(0), p.box.b)
                close()
            }
            val c = color(palette, t)
            fill.shader = LinearGradient(0f, top, 0f, p.box.b, c, c and RGB, Shader.TileMode.CLAMP)
            canvas.drawPath(area, fill)
            fill.shader = null
        }
        stroke.color = line
        stroke.strokeWidth = p.stroke
        canvas.drawPath(path, stroke)
        if (p.dot) {
            fill.color = line
            canvas.drawCircle(x(v.size - 1), y(v.size - 1), p.stroke * DOT, fill)
        }
    }

    private fun line(canvas: Canvas, p: Line, palette: Palette) {
        stroke.color = color(palette, p.tint)
        stroke.strokeWidth = p.width
        canvas.drawLine(p.x1, p.y1, p.x2, p.y2, stroke)
    }

    private fun icon(canvas: Canvas, p: Icon, palette: Palette, density: Float) {
        val d = icons.getOrPut(p.sym) { requireNotNull(context.getDrawable(drawable(p.sym))).mutate() }
        d.setTint(color(palette, p.tint))
        // Draw at whole pixels for crisp symbols.
        canvas.save()
        canvas.scale(1f / density, 1f / density)
        d.setBounds((p.box.l * density).roundToInt(), (p.box.t * density).roundToInt(), (p.box.r * density).roundToInt(), (p.box.b * density).roundToInt())
        d.draw(canvas)
        canvas.restore()
    }

    private fun glyphs(canvas: Canvas, g: Glyphs, palette: Palette, rond: Float, density: Float) {
        TextPaints.configure(text, faces, g.type, rond, density)
        text.color = color(palette, g.tint)
        canvas.save()
        canvas.scale(1f / density, 1f / density)
        canvas.drawText(g.text, g.x * density, g.baseline * density, text)
        canvas.restore()
    }

    private fun drawable(s: Sym): Int = when (s) {
        Sym.LAPTOP -> R.drawable.sym_laptop_windows
        Sym.CPU -> R.drawable.sym_memory
        Sym.RAM -> R.drawable.sym_memory_alt
        Sym.GPU -> R.drawable.sym_developer_board
        Sym.DOWN -> R.drawable.sym_arrow_downward
        Sym.UP -> R.drawable.sym_arrow_upward
        Sym.DISK -> R.drawable.sym_hard_drive
        Sym.BATTERY -> R.drawable.sym_battery_5_bar
        Sym.BATTERY_LOW -> R.drawable.sym_battery_alert
        Sym.CHARGING -> R.drawable.sym_battery_charging_full
        Sym.POWER -> R.drawable.sym_power
        Sym.TEMP -> R.drawable.sym_thermostat
        Sym.FAN -> R.drawable.sym_mode_fan
        Sym.WIFI -> R.drawable.sym_wifi
        Sym.WIFI_OFF -> R.drawable.sym_wifi_off
        Sym.CLAUDE -> R.drawable.sym_terminal
        Sym.AI -> R.drawable.sym_auto_awesome
        Sym.PLAY -> R.drawable.sym_play_arrow
        Sym.CHECK -> R.drawable.sym_check_circle
        Sym.ERROR -> R.drawable.sym_error
        Sym.WARNING -> R.drawable.sym_warning
        Sym.LOCK -> R.drawable.sym_lock
        Sym.LINK -> R.drawable.sym_link
        Sym.BEDTIME -> R.drawable.sym_bedtime
        Sym.HOURGLASS -> R.drawable.sym_hourglass_top
        Sym.SCHEDULE -> R.drawable.sym_schedule
        Sym.SPEED -> R.drawable.sym_speed
        Sym.REMOTE -> R.drawable.sym_public
        Sym.BOLT -> R.drawable.sym_bolt
        Sym.SENSORS -> R.drawable.sym_sensors
        Sym.FIRE -> R.drawable.sym_local_fire_department
        Sym.CLEAN -> R.drawable.sym_cleaning_services
    }

    private companion object {
        const val RGB = 0x00FFFFFF
        const val ALPHA_SHIFT = 24
        const val FULL = 360f
        const val START = -90f
        const val TRACK_GAP = 4f
        const val MAX_GAP = 30f
        const val MIN_SWEEP = 0.5f
        const val WAVELENGTH = 18f
        const val WAVE_AMP = 1.6f
        const val WAVE_STROKE = 0.62f
        const val WAVE_BAR_AMP = 0.32f
        const val STOP_DOT = 0.22f
        const val MIN_LEN = 0.5f
        const val SMOOTH = 6f
        const val DOT = 1.5f
    }
}

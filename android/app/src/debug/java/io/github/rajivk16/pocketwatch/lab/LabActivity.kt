package io.github.rajivk16.pocketwatch.lab

import android.app.Activity
import android.graphics.Bitmap
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import io.github.rajivk16.pocketwatch.AppGraph
import io.github.rajivk16.pocketwatch.R
import io.github.rajivk16.pocketwatch.widget.layout.Frame
import io.github.rajivk16.pocketwatch.widget.layout.Kind
import io.github.rajivk16.pocketwatch.widget.layout.SampleState
import io.github.rajivk16.pocketwatch.widget.layout.Samples
import io.github.rajivk16.pocketwatch.widget.layout.Scene
import io.github.rajivk16.pocketwatch.widget.options.Density
import io.github.rajivk16.pocketwatch.widget.options.Figure
import io.github.rajivk16.pocketwatch.widget.options.Accent
import io.github.rajivk16.pocketwatch.widget.options.GaugeStyle
import io.github.rajivk16.pocketwatch.widget.options.SparkWindow
import io.github.rajivk16.pocketwatch.widget.options.ThemeChoice
import io.github.rajivk16.pocketwatch.widget.options.WidgetOptions
import java.io.File

/**
 * The Widget lab (debug builds only): every widget at a matrix of sizes and states, painted by the real
 * renderer from sample data, in one scrolling page. The visual QA harness.
 *
 * Extras narrow it down (all optional, comma lists): `kind` (VITALS, PULSE, ...), `state` (LIVE, STALE, ...),
 * `size` ("360x190"), and `accent`, `gauge`, `figure`, `window`, `density` override the options. `export` writes
 * each widget's picker preview PNG to the app's external files dir (`previews/`), for the static drawables:
 *
 *     adb shell am start -n io.github.rajivk16.pocketwatch/io.github.rajivk16.pocketwatch.lab.LabActivity --es kind VITALS,PULSE --es state LIVE,STALE
 *     adb shell am start -n io.github.rajivk16.pocketwatch/io.github.rajivk16.pocketwatch.lab.LabActivity --ez export true
 */
class LabActivity : Activity() {
    private data class Case(val kind: Kind, val frame: Frame, val state: SampleState, val options: WidgetOptions)

    private val graph by lazy { AppGraph.from(this) }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val now = graph.clock.nowMs()
        if (intent.getBooleanExtra(EXTRA_EXPORT, false)) export(now)
        val cases = cases()
        val list = ListView(this).apply {
            setBackgroundColor(WALLPAPER)
            divider = null
            adapter = Adapter(cases, now)
            fitsSystemWindows = true
        }
        setContentView(list)
    }

    private fun filter(name: String): Set<String>? =
        intent.getStringExtra(name)?.split(',')?.map { it.trim().uppercase() }?.filter { it.isNotEmpty() }?.toSet()

    private inline fun <reified E : Enum<E>> pick(name: String): E? =
        intent.getStringExtra(name)?.let { v -> enumValues<E>().firstOrNull { it.name.equals(v, ignoreCase = true) } }

    private fun cases(): List<Case> {
        val kinds = filter(EXTRA_KIND)
        val states = filter(EXTRA_STATE)
        val sizes = filter(EXTRA_SIZE)
        val o = WidgetOptions().let { d ->
            d.copy(
                accent = pick<Accent>(EXTRA_ACCENT) ?: d.accent,
                gauge = pick<GaugeStyle>(EXTRA_GAUGE) ?: d.gauge,
                figure = pick<Figure>(EXTRA_FIGURE) ?: d.figure,
                window = pick<SparkWindow>(EXTRA_WINDOW) ?: d.window,
                density = pick<Density>(EXTRA_DENSITY) ?: d.density,
                theme = pick<ThemeChoice>(EXTRA_THEME) ?: d.theme,
            )
        }
        return Kind.entries.filter { kinds == null || it.name in kinds }.flatMap { kind ->
            val matrix = if (kind == Kind.PULSE) PULSE_SIZES + SIZES else SIZES
            matrix.filter { sizes == null || "${it.w.toInt()}X${it.h.toInt()}" in sizes }.flatMap { f ->
                SampleState.entries.filter { states == null || it.name in states }.map { Case(kind, f, it, o) }
            }
        }
    }

    private fun print(c: Case, now: Long): Bitmap {
        val armed = if (c.state == SampleState.RUNNING) Samples.ARMED_ID else null
        val scene = Scene(Samples.view(c.state, now), c.options, armed)
        val dl = graph.renderer.compose(c.kind, scene, c.frame, now)
        return graph.renderer.bitmap(dl, resources.displayMetrics.density, graph.renderer.lookOf(scene))
    }

    private fun export(now: Long) {
        val dir = File(getExternalFilesDir(null), EXPORT_DIR).apply { mkdirs() }
        for (kind in Kind.entries) {
            val scene = Scene(Samples.view(SampleState.LIVE, now), WidgetOptions())
            val dl = graph.renderer.compose(kind, scene, kind.preview, now)
            val bmp = graph.renderer.bitmap(dl, EXPORT_DENSITY, graph.renderer.lookOf(scene))
            File(dir, "preview_${kind.name.lowercase()}.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, PNG_QUALITY, it) }
            bmp.recycle()
        }
        Log.i(TAG, "exported previews to $dir")
    }

    private inner class Adapter(private val cases: List<Case>, private val now: Long) : BaseAdapter() {
        override fun getCount() = cases.size
        override fun getItem(position: Int) = cases[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView as? LinearLayout ?: newRow()
            val c = cases[position]
            val caption = row.getChildAt(0) as TextView
            caption.text = getString(R.string.lab_caption, c.kind.name, c.frame.w.toInt(), c.frame.h.toInt(), c.state.name)
            (row.getChildAt(1) as ImageView).setImageBitmap(print(c, now))
            return row
        }

        private fun newRow(): LinearLayout {
            val d = resources.displayMetrics.density
            return LinearLayout(this@LabActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((PAD * d).toInt(), (PAD * d).toInt(), (PAD * d).toInt(), 0)
                addView(TextView(context).apply {
                    setTextColor(CAPTION)
                    textSize = CAPTION_SP
                    typeface = resources.getFont(R.font.gscode)
                })
                addView(ImageView(context).apply { setPadding(0, (GAP * d).toInt(), 0, 0) })
            }
        }
    }

    private companion object {
        const val TAG = "WidgetLab"

        /** A launcher-like wallpaper, so each print's edges show. */
        const val WALLPAPER = 0xFF2A2D35.toInt()

        /** Caption text on the wallpaper. */
        const val CAPTION = 0xFFE3E2E6.toInt()
        const val EXTRA_KIND = "kind"
        const val EXTRA_STATE = "state"
        const val EXTRA_SIZE = "size"
        const val EXTRA_ACCENT = "accent"
        const val EXTRA_GAUGE = "gauge"
        const val EXTRA_FIGURE = "figure"
        const val EXTRA_WINDOW = "window"
        const val EXTRA_DENSITY = "density"
        const val EXTRA_THEME = "theme"
        const val EXTRA_EXPORT = "export"
        const val EXPORT_DIR = "previews"
        const val EXPORT_DENSITY = 2f
        const val PNG_QUALITY = 100
        const val PAD = 16f
        const val GAP = 6f
        const val CAPTION_SP = 11f

        val SIZES = listOf(
            Frame(110f, 110f), Frame(120f, 110f), Frame(150f, 150f), Frame(180f, 110f), Frame(180f, 180f),
            Frame(250f, 110f), Frame(250f, 180f), Frame(250f, 250f), Frame(300f, 146f), Frame(360f, 110f),
            Frame(360f, 190f), Frame(360f, 250f), Frame(360f, 400f), Frame(360f, 480f), Frame(150f, 300f),
        )
        val PULSE_SIZES = listOf(Frame(70f, 50f), Frame(90f, 70f), Frame(150f, 60f), Frame(180f, 80f))
    }
}

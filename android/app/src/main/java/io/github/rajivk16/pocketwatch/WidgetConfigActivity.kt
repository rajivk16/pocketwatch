package io.github.rajivk16.pocketwatch

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.rajivk16.pocketwatch.service.LiveService
import io.github.rajivk16.pocketwatch.ui.app.OptionRows
import io.github.rajivk16.pocketwatch.ui.app.PreviewPrinter
import io.github.rajivk16.pocketwatch.ui.app.rememberTick
import io.github.rajivk16.pocketwatch.ui.parts.ShapeBadge
import io.github.rajivk16.pocketwatch.ui.parts.Sym
import io.github.rajivk16.pocketwatch.ui.state.GalleryModel
import io.github.rajivk16.pocketwatch.ui.state.OptionSheet
import io.github.rajivk16.pocketwatch.ui.theme.AppTheme
import io.github.rajivk16.pocketwatch.ui.theme.LocalLook
import io.github.rajivk16.pocketwatch.widget.CatalogEntry
import io.github.rajivk16.pocketwatch.widget.WidgetCatalog
import io.github.rajivk16.pocketwatch.widget.WidgetViews
import io.github.rajivk16.pocketwatch.widget.layout.Scene

/**
 * Widget setup: opened by the launcher when a widget is placed or reconfigured. The options come from the kind's
 * schema (the same rows as the gallery's sheet); the preview is the real renderer at the widget's real size, live
 * once a second (samples until the laptop answers). Place stores the options and paints the widget.
 */
class WidgetConfigActivity : ComponentActivity() {
    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private val graph by lazy { AppGraph.from(this) }
    private var active = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)
        widgetId = intent?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        val provider = AppWidgetManager.getInstance(this).getAppWidgetInfo(widgetId)?.provider?.className
        val entry = WidgetCatalog.forProvider(provider)
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID || entry == null) {
            finish()
            return
        }
        active = true
        val start = OptionSheet(entry.kind, graph.optionStore.forWidget(widgetId, entry.kind))
        setContent {
            AppTheme {
                val dark = LocalLook.current.dark
                LaunchedEffect(dark) {
                    val bars = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    enableEdgeToEdge(bars, bars)
                }
                Setup(entry, start, onPlace = ::done, onCancel = ::finish)
            }
        }
    }

    @Composable
    private fun Setup(entry: CatalogEntry, start: OptionSheet, onPlace: (OptionSheet) -> Unit, onCancel: () -> Unit) {
        var sheet by remember { mutableStateOf(start) }
        val tick = rememberTick(graph)
        val printer = remember { PreviewPrinter(graph.renderer) }
        DisposableEffect(printer) { onDispose { printer.close() } }
        val placed = WidgetViews.frame(this, AppWidgetManager.getInstance(this), widgetId)
        val frame = if (placed.w > MIN_PLACED && placed.h > MIN_PLACED) placed else entry.kind.preview
        val src = GalleryModel.source(tick.view, tick.nowMs)
        var art by remember { mutableStateOf<ImageBitmap?>(null) }
        var said by remember { mutableStateOf("") }
        val cs = MaterialTheme.colorScheme
        Surface(Modifier.fillMaxSize(), color = cs.surface) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ShapeBadge(LocalLook.current.theme.signature, cs.primaryContainer, Modifier.size(44.dp)) { Sym(R.drawable.sym_widgets, tint = cs.onPrimaryContainer, size = 22.dp) }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(stringResource(R.string.cfg_kicker), style = MaterialTheme.typography.labelLargeEmphasized, color = cs.primary)
                        Text(stringResource(entry.title), style = MaterialTheme.typography.headlineMediumEmphasized, color = cs.onSurface)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(stringResource(entry.blurb), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                Spacer(Modifier.height(20.dp))
                BoxWithConstraints(Modifier.fillMaxWidth().background(cs.surfaceContainerHighest, MaterialTheme.shapes.extraLarge).padding(20.dp), contentAlignment = Alignment.Center) {
                    val px = with(LocalDensity.current) { maxWidth.toPx() }
                    // Painted at the size it is shown, so a small widget is crisp, not blown up.
                    val density = (px / frame.w).coerceAtMost(LocalDensity.current.density * MAX_ZOOM)
                    LaunchedEffect(sheet.options, tick.nowMs / TICK_MS, LocalLook.current) {
                        printer.request(KEY, entry.kind, Scene(src.view, sheet.options, graph.actionArm.armed()), frame, tick.nowMs, density) { bmp, d ->
                            art = bmp.asImageBitmap()
                            said = d
                        }
                    }
                    Box(Modifier.fillMaxWidth(if (frame.w < frame.h * 1.2f) 0.65f else 1f).aspectRatio(frame.w / frame.h)) {
                        art?.let { Image(it, said, Modifier.fillMaxSize()) }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(if (src.live) R.string.cfg_note_live else R.string.cfg_note_sample, frame.w.toInt(), frame.h.toInt()),
                    style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, modifier = Modifier.align(Alignment.CenterHorizontally),
                )
                Spacer(Modifier.height(24.dp))
                OptionRows(sheet) { k, c -> sheet = sheet.choose(k, c) }
                Spacer(Modifier.height(28.dp))
                Button(onClick = { onPlace(sheet) }, modifier = Modifier.fillMaxWidth().height(ButtonDefaults.MediumContainerHeight), contentPadding = ButtonDefaults.MediumContentPadding) {
                    Sym(R.drawable.sym_check, size = 20.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.btn_print), style = MaterialTheme.typography.titleMediumEmphasized)
                }
                TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.link_cancel)) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!active) return
        graph.repository.acquireInterest()
        if (graph.repository.isPaired) LiveService.start(this)
    }

    override fun onPause() {
        if (active) graph.repository.releaseInterest()
        super.onPause()
    }

    private fun done(sheet: OptionSheet) {
        graph.optionStore.save(widgetId, sheet.options)
        graph.widgets.printNow(intArrayOf(widgetId))
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        LiveService.start(this)
        finish()
    }

    private companion object {
        const val TICK_MS = 1_000L
        const val MIN_PLACED = 60f
        const val MAX_ZOOM = 2f
        const val KEY = "config"
    }
}

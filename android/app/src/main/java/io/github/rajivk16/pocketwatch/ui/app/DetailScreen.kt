package io.github.rajivk16.pocketwatch.ui.app

import androidx.activity.compose.PredictiveBackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.rajivk16.pocketwatch.R
import io.github.rajivk16.pocketwatch.core.Format
import io.github.rajivk16.pocketwatch.core.HapticPlan
import io.github.rajivk16.pocketwatch.model.HistorySeries
import io.github.rajivk16.pocketwatch.ui.parts.Fact
import io.github.rajivk16.pocketwatch.ui.parts.Sym
import io.github.rajivk16.pocketwatch.ui.parts.rememberHaptics
import io.github.rajivk16.pocketwatch.ui.state.Chart
import io.github.rajivk16.pocketwatch.ui.state.DetailLoad
import io.github.rajivk16.pocketwatch.ui.state.DetailLoads
import io.github.rajivk16.pocketwatch.ui.state.Glance
import io.github.rajivk16.pocketwatch.ui.state.Readout
import io.github.rajivk16.pocketwatch.ui.theme.figureStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** A window of time the chart shows: the phone's own live buffer (seconds) or a `/history` span. */
private enum class Span(@param:StringRes val label: Int, val seconds: Int) {
    NOW(R.string.detail_now, 0),
    TEN_MIN(R.string.detail_span_10m, 600),
    HOUR(R.string.detail_span_1h, 3600),
    SIX_HOURS(R.string.detail_span_6h, 21600),
    DAY(R.string.detail_span_24h, 86400),
}

/**
 * One reading over time, opened from a glance tile or a "Needs a look" card (DESIGN "What's unusual leads"):
 * the figure, a min / mean / max chart you can scrub with a finger (a light haptic tick per bucket, a firmer one
 * on the peak), the low / average / peak of the window, and spans from the phone's live buffer to 24 hours from
 * the laptop. Predictive back shrinks the screen with the gesture before it lets go.
 */
@Composable
fun DetailScreen(host: AppHost, tick: Tick, readout: Readout, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val buffer = readout.buffer(tick.view.history)
    var span by remember(readout) { mutableStateOf(if (buffer.size > 1) Span.NOW else Span.HOUR) }
    var load by remember(readout, span) { mutableStateOf<DetailLoad>(DetailLoad.Waiting) }
    val haptics = rememberHaptics()
    val series = readout.series ?: return
    val latestBuffer by rememberUpdatedState(buffer)

    // A laptop span asks now and every 30 s while open, so new minutes arrive and a laptop that stops answering
    // shows as stale (the last history stays on screen) rather than as an old agent.
    LaunchedEffect(readout, span) {
        if (span == Span.NOW) return@LaunchedEffect
        while (true) {
            val reply = withContext(Dispatchers.IO) { host.graph.agent.history(series, span.seconds) }
            load = DetailLoads.after(load, reply, latestBuffer, host.graph.clock.nowMs())
            delay(DetailLoads.REFRESH_MS)
        }
    }
    // The phone's buffer ends at the last reading that arrived, not at "now": a stalled laptop reads as minutes ago.
    val lastLiveMs = tick.view.snapshot.lastLiveMs ?: tick.nowMs
    val shown: DetailLoad = if (span == Span.NOW) DetailLoad.Ready(HistorySeries.fromBuffer(buffer, lastLiveMs)) else load

    // Predictive back: the screen follows the gesture, then closes (or springs back if cancelled).
    val back = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    PredictiveBackHandler { progress ->
        try {
            progress.collect { back.snapTo(it.progress) }
            onClose()
        } catch (e: CancellationException) {
            scope.launch { back.animateTo(0f) }
            throw e
        }
    }

    val tile = Glance.of(tick.view.stats ?: return, tick.view.history).firstOrNull { it.readout == readout }
    Column(
        modifier
            .fillMaxSize()
            .graphicsLayer {
                val s = 1f - BACK_SHRINK * back.value
                scaleX = s
                scaleY = s
            }
            .background(cs.surface)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 8.dp),
    ) {
        FilledTonalIconButton(onClick = onClose) { Sym(R.drawable.sym_arrow_back, description = stringResource(R.string.detail_back)) }
        Spacer(Modifier.height(20.dp))
        Row {
            Sym(icon(readout), tint = cs.onSurfaceVariant, size = 20.dp)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(label(readout)), style = MaterialTheme.typography.titleMedium, color = cs.onSurfaceVariant, modifier = Modifier.semantics { heading() })
        }
        Row {
            Text(tile?.value ?: "–", style = figureStyle(FIGURE), color = if (tile?.hot == true) cs.error else cs.onSurface)
            tile?.unit?.takeIf { it.isNotEmpty() }?.let {
                Text(it, style = figureStyle(UNIT), color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 22.dp))
            }
        }
        (tile?.noteRes?.let { stringResource(it, tile.noteArg.orEmpty()) } ?: tile?.note)?.let {
            Text(it, style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant)
        }
        Spacer(Modifier.height(24.dp))

        SpanPicker(span, available = { it != Span.NOW || buffer.size > 1 }) {
            haptics.play(HapticPlan.Feel.TICK)
            span = it
        }
        Spacer(Modifier.height(20.dp))

        when (val l = shown) {
            DetailLoad.Waiting -> Note(stringResource(R.string.detail_loading))
            DetailLoad.OldAgent -> Note(stringResource(R.string.detail_old_agent))
            DetailLoad.NotAnswering -> Note(stringResource(R.string.detail_not_answering))
            is DetailLoad.Ready -> {
                val chart = remember(l.series, readout) { Chart.of(l.series, readout.percent, readout.fitted) }
                if (chart.peak == null) {
                    Note(stringResource(R.string.detail_empty))
                } else {
                    ChartView(chart, l.series, readout to span, readout, stringResource(span.label), tick.nowMs / MS_PER_S, onBucket = { i ->
                        haptics.play(if (i == chart.peakIndex) HapticPlan.Feel.TEXTURE_PEAK else HapticPlan.Feel.TEXTURE_LOW)
                    })
                    if (l.stale) {
                        Spacer(Modifier.height(8.dp))
                        Note(stringResource(R.string.detail_stale))
                    }
                    if (l.series.fromPhone && span != Span.NOW) {
                        Spacer(Modifier.height(8.dp))
                        Note(stringResource(R.string.detail_phone_only))
                    }
                    Spacer(Modifier.height(20.dp))
                    HorizontalDivider(color = cs.outlineVariant)
                    Spacer(Modifier.height(16.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Fact(stringResource(R.string.detail_low), format(readout, chart.low))
                        Fact(stringResource(R.string.detail_average), format(readout, chart.average))
                        Fact(stringResource(R.string.detail_peak), format(readout, chart.peak), valueColor = cs.primary)
                    }
                }
            }
        }
        Spacer(Modifier.height(48.dp))
    }
}

@Composable
private fun SpanPicker(selected: Span, available: (Span) -> Boolean, onPick: (Span) -> Unit) {
    val spans = Span.entries.filter(available)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        spans.forEachIndexed { i, s ->
            val shapes = when (i) {
                0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                spans.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
            }
            ToggleButton(
                checked = s == selected,
                onCheckedChange = { if (it) onPick(s) },
                shapes = shapes,
                contentPadding = PaddingValues(horizontal = SPAN_PAD_DP.dp),
                modifier = Modifier.weight(1f).semantics { role = Role.RadioButton },
            ) {
                Text(stringResource(s.label), maxLines = 1, softWrap = false)
            }
        }
    }
}

@Composable
private fun Note(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** The band of min to max, the mean on top, gaps left open; a finger anywhere reads that minute. */
@Composable
private fun ChartView(chart: Chart, series: HistorySeries, key: Any, readout: Readout, spanLabel: String, nowS: Long, onBucket: (Int) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val n = chart.buckets.size
    // Gesture state is keyed on the reading and span ([key]), not on the series: the live buffer is rebuilt every
    // second, and a key that changes under a finger would drop the drag mid-scrub.
    var finger by remember(key) { mutableIntStateOf(-1) }
    val count by rememberUpdatedState(n)
    val bucket by rememberUpdatedState(onBucket)
    val band = cs.primary.copy(alpha = BAND_ALPHA)
    val line = cs.primary
    val rule = cs.outline
    val spoken = stringResource(R.string.a11y_chart, stringResource(label(readout)), spanLabel, format(readout, chart.low), format(readout, chart.average), format(readout, chart.peak))
    val readoutText = if (finger in 0 until n) {
        val b = chart.buckets[finger]
        val ago = Chart.agoS(series, finger, nowS)
        val agoText = when {
            ago < SECONDS_PER_MINUTE -> stringResource(R.string.detail_ago_s, ago.toInt())
            ago < SECONDS_PER_HOUR -> stringResource(R.string.detail_ago_min, (ago / SECONDS_PER_MINUTE).toInt())
            else -> stringResource(R.string.detail_ago_h, (ago / SECONDS_PER_HOUR).toInt(), ((ago % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE).toInt())
        }
        if (b == null) "${stringResource(R.string.detail_gap)} · $agoText" else "${format(readout, b.mean)} · $agoText"
    } else {
        stringResource(R.string.detail_scrub_hint)
    }
    Text(readoutText, style = MaterialTheme.typography.labelLarge, color = if (finger >= 0) cs.primary else cs.onSurfaceVariant)
    Spacer(Modifier.height(8.dp))
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(CHART_DP.dp)
            .semantics { contentDescription = spoken }
            .pointerInput(key) {
                fun move(x: Float) {
                    val i = Chart.indexAt(x, size.width.toFloat(), count)
                    if (i != finger) {
                        finger = i
                        bucket(i)
                    }
                }
                detectTapGestures(onPress = { move(it.x); tryAwaitRelease(); finger = -1 })
            }
            .pointerInput(key) {
                detectDragGestures(
                    onDragStart = { finger = Chart.indexAt(it.x, size.width.toFloat(), count).also(bucket) },
                    onDragEnd = { finger = -1 },
                    onDragCancel = { finger = -1 },
                ) { change, _ ->
                    val i = Chart.indexAt(change.position.x, size.width.toFloat(), count)
                    if (i != finger) {
                        finger = i
                        bucket(i)
                    }
                }
            },
    ) {
        val w = size.width
        val h = size.height
        val step = if (n > 1) w / (n - 1) else w
        val range = chart.top - chart.bottom
        fun y(v: Double) = (h - ((v - chart.bottom) / range).toFloat().coerceIn(0f, 1f) * h)
        var bandPath = Path()
        var meanPath = Path()
        var open = false
        val lower = mutableListOf<Offset>()
        fun closeBand() {
            if (lower.isNotEmpty()) {
                lower.asReversed().forEach { bandPath.lineTo(it.x, it.y) }
                bandPath.close()
                drawPath(bandPath, band)
                drawPath(meanPath, line, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
            }
            bandPath = Path()
            meanPath = Path()
            lower.clear()
            open = false
        }
        chart.buckets.forEachIndexed { i, b ->
            val x = i * step
            if (b == null) {
                closeBand()
            } else {
                if (!open) {
                    bandPath.moveTo(x, y(b.max))
                    meanPath.moveTo(x, y(b.mean))
                    open = true
                } else {
                    bandPath.lineTo(x, y(b.max))
                    meanPath.lineTo(x, y(b.mean))
                }
                lower += Offset(x, y(b.min))
            }
        }
        closeBand()
        if (finger in 0 until n) {
            val x = finger * step
            drawLine(rule, Offset(x, 0f), Offset(x, h), strokeWidth = 1.dp.toPx())
        }
    }
}

@StringRes
fun label(r: Readout): Int = when (r) {
    Readout.CPU -> R.string.live_cpu
    Readout.RAM -> R.string.live_ram
    Readout.GPU -> R.string.live_gpu
    Readout.CPU_TEMP -> R.string.glance_cpu_temp
    Readout.FANS -> R.string.glance_fans
    Readout.DRIVE -> R.string.glance_drive
    Readout.DOWN -> R.string.glance_down
    Readout.UP -> R.string.glance_up
    Readout.BATTERY -> R.string.live_battery
    Readout.UPTIME -> R.string.live_uptime
}

@DrawableRes
fun icon(r: Readout): Int = when (r) {
    Readout.CPU -> R.drawable.sym_memory
    Readout.RAM -> R.drawable.sym_memory_alt
    Readout.GPU -> R.drawable.sym_developer_board
    Readout.CPU_TEMP -> R.drawable.sym_thermostat
    Readout.FANS -> R.drawable.sym_mode_fan
    Readout.DRIVE -> R.drawable.sym_hard_drive
    Readout.DOWN -> R.drawable.sym_arrow_downward
    Readout.UP -> R.drawable.sym_arrow_upward
    Readout.BATTERY -> R.drawable.sym_battery_5_bar
    Readout.UPTIME -> R.drawable.sym_schedule
}

/** A value of [r] the way its tile prints it. */
fun format(r: Readout, v: Double?): String = when {
    v == null -> "–"
    r == Readout.DOWN || r == Readout.UP -> Format.rateFromKbps(v)
    r == Readout.CPU_TEMP -> "${v.roundToInt()} °C"
    r.percent -> "${v.roundToInt()} %"
    else -> v.roundToInt().toString()
}

private const val FIGURE = 72f
private const val UNIT = 28f
private const val CHART_DP = 200
private const val SPAN_PAD_DP = 6
private const val BAND_ALPHA = 0.18f
private const val BACK_SHRINK = 0.1f
private const val MS_PER_S = 1000L
private const val SECONDS_PER_MINUTE = 60L
private const val SECONDS_PER_HOUR = 3600L

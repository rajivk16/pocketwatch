package io.github.rajivk16.pocketwatch.ui.app

import androidx.annotation.DrawableRes
import io.github.rajivk16.pocketwatch.ui.state.Tile
import io.github.rajivk16.pocketwatch.ui.state.Readout
import io.github.rajivk16.pocketwatch.ui.state.Glance
import io.github.rajivk16.pocketwatch.ui.state.Attention
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.animation.AnimatedVisibility
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import io.github.rajivk16.pocketwatch.core.HapticPlan.Feel
import io.github.rajivk16.pocketwatch.ui.parts.rememberHaptics
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.rajivk16.pocketwatch.R
import io.github.rajivk16.pocketwatch.core.Format
import io.github.rajivk16.pocketwatch.model.Stats
import io.github.rajivk16.pocketwatch.theme.Silhouette
import io.github.rajivk16.pocketwatch.ui.Copy
import io.github.rajivk16.pocketwatch.ui.parts.CountingFigure
import io.github.rajivk16.pocketwatch.ui.parts.LedgerRow
import io.github.rajivk16.pocketwatch.ui.parts.LoadBar
import io.github.rajivk16.pocketwatch.ui.parts.Pulse
import io.github.rajivk16.pocketwatch.ui.parts.Reveal
import io.github.rajivk16.pocketwatch.ui.parts.SectionTitle
import io.github.rajivk16.pocketwatch.ui.parts.ShapeBadge
import io.github.rajivk16.pocketwatch.ui.parts.Sparkline
import io.github.rajivk16.pocketwatch.ui.parts.Sym
import io.github.rajivk16.pocketwatch.ui.parts.unit
import io.github.rajivk16.pocketwatch.ui.state.Cause
import io.github.rajivk16.pocketwatch.ui.state.Condition
import io.github.rajivk16.pocketwatch.ui.state.Conditions
import io.github.rajivk16.pocketwatch.ui.state.Dashboard
import io.github.rajivk16.pocketwatch.ui.state.Headline
import io.github.rajivk16.pocketwatch.ui.state.LiveModels
import io.github.rajivk16.pocketwatch.ui.state.Pulses
import io.github.rajivk16.pocketwatch.ui.state.Status
import io.github.rajivk16.pocketwatch.ui.state.StatusKind
import io.github.rajivk16.pocketwatch.ui.theme.color
import io.github.rajivk16.pocketwatch.ui.theme.figureStyle
import kotlin.math.roundToInt

/**
 * Live (DESIGN "What's unusual leads"): the hero (the pulse, the verdict, the link), then the cards for whatever
 * needs a look (none when calm), Claude Code, and the glance grid in a fixed order; every tile and card opens its
 * detail screen through a container transform. The cores, the sensor ledger and the busiest processes follow.
 * With no reading, the hero is a poster for the state with the one action that helps.
 */
@Composable
fun LiveScreen(host: AppHost, tick: Tick, opened: Readout? = null, onOpen: (Readout) -> Unit = {}) {
    val model = LiveModels.of(tick.view, tick.nowMs)
    val status = model.status
    val d = model.dashboard
    val condition = Conditions.of(tick.view.stats, status)
    val seen = remember { mutableSetOf<String>() }
    val stats = tick.view.stats
    val looks = if (stats != null && status.fresh) Attention.of(stats, tick.view.history) else emptyList()
    // A Claude session finished while Live is open: one ARRIVAL, the only haptic the app plays unprompted.
    val haptics = rememberHaptics()
    val finishes = host.graph.claudeFinishes
    var heard by remember { mutableIntStateOf(finishes) }
    LaunchedEffect(finishes) {
        if (finishes != heard) {
            heard = finishes
            haptics.play(Feel.ARRIVAL)
        }
    }
    LazyColumn(Modifier.fillMaxWidth(), contentPadding = LivePadding) {
        item(key = "hero") { Reveal("hero", 0, seen) { Hero(host, condition, d, status, tick) } }
        if (d != null && stats != null) {
            if (looks.isNotEmpty()) item(key = "looks") { Reveal("looks", 1, seen) { Looks(looks, onOpen) } }
            item(key = "claude") { Reveal("claude", 2, seen) { ClaudePanel(d) } }
            item(key = "glance") { Reveal("glance", 3, seen) { Ruled { GlanceGrid(Glance.of(stats, tick.view.history), status.fresh, opened, onOpen) } } }
            item(key = "hood") { Reveal("hood", 4, seen) { Ruled { Hood(d, status.fresh) } } }
            if (!d.sensors.empty) item(key = "sensors") { Reveal("sensors", 5, seen) { Ruled { SensorsPanel(d) } } }
            if (d.top.isNotEmpty()) item(key = "top") { Reveal("top", 6, seen) { Ruled { TopPanel(d) } } }
            item(key = "footer") {
                val ctx = LocalContext.current
                val text = if (status.fresh) stringResource(R.string.live_footer, d.latencyMs.toInt())
                else stringResource(R.string.live_footer_stale, tick.view.snapshot.lastLiveMs?.let { Copy.clock(ctx, it) } ?: "–")
                Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.fillMaxWidth().padding(top = 24.dp), textAlign = TextAlign.Center)
            }
        }
    }
}

// ---------------------------------------------------------------- needs a look

@StringRes
private fun lookTitle(c: Attention.Concern): Int = when (c) {
    Attention.Concern.BATTERY_LOW -> R.string.concern_battery_low
    Attention.Concern.HOT -> R.string.concern_hot
    Attention.Concern.GPU_THROTTLED -> R.string.concern_gpu_throttled
    Attention.Concern.GPU_HOT -> R.string.concern_gpu_hot
    Attention.Concern.RAM_FULL -> R.string.concern_ram_full
    Attention.Concern.DISK_FULL -> R.string.concern_disk_full
    Attention.Concern.CPU_BUSY -> R.string.concern_cpu_busy
}

/** One card per concern, most urgent first: the figure in the error colour, what it is, the likely cause. */
@Composable
private fun Looks(looks: List<Attention.Look>, onOpen: (Readout) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(top = SECTION_DP.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.concern_title), style = MaterialTheme.typography.labelLarge, color = cs.error, modifier = Modifier.semantics { heading() })
        looks.forEach { look ->
            val target = Readout.forConcern(look.concern)
            val title = stringResource(lookTitle(look.concern))
            val cause = look.cause?.let {
                when (look.concern) {
                    Attention.Concern.DISK_FULL, Attention.Concern.BATTERY_LOW -> it
                    Attention.Concern.GPU_THROTTLED -> stringResource(R.string.concern_cause_reason, it)
                    else -> stringResource(R.string.concern_cause_process, it)
                }
            }
            val spoken = stringResource(R.string.a11y_look, title, look.figure, cause.orEmpty())
            Surface(
                onClick = { target?.let(onOpen) },
                enabled = target != null,
                shape = MaterialTheme.shapes.large,
                color = cs.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = spoken },
            ) {
                Row(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(look.figure, style = figureStyle(LOOK_FIGURE), color = cs.error, maxLines = 1)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.titleMedium, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        cause?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                    if (look.series.size > 1) {
                        Spacer(Modifier.width(12.dp))
                        Sparkline(look.series.unit(window = look.series.size), cs.error, Modifier.width(72.dp).height(32.dp))
                    }
                }
            }
        }
    }
}

private const val LOOK_FIGURE = 32f

// ---------------------------------------------------------------- at a glance

/** Every reading, two to a row, always in the same order; tiles with history open their detail screen. */
@Composable
private fun GlanceGrid(tiles: List<Tile>, fresh: Boolean, opened: Readout?, onOpen: (Readout) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(TILE_GAP.dp)) {
        SectionTitle(stringResource(R.string.glance_title))
        tiles.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(TILE_GAP.dp)) {
                row.forEach { t -> GlanceTile(t, fresh, opened, onOpen, Modifier.weight(1f)) }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun GlanceTile(t: Tile, fresh: Boolean, opened: Readout?, onOpen: (Readout) -> Unit, modifier: Modifier) {
    // A fixed height keeps the grid still while a tile is away as its detail screen.
    Box(modifier.height(TILE_DP.dp)) {
        AnimatedVisibility(visible = opened != t.readout, enter = fadeIn(), exit = fadeOut()) {
            TileBody(t, fresh, onOpen, Modifier.fillMaxSize().tileTransform(t.readout, this))
        }
    }
}

@Composable
private fun TileBody(t: Tile, fresh: Boolean, onOpen: (Readout) -> Unit, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val label = stringResource(label(t.readout))
    val figure = listOf(t.value, t.unit).filter { it.isNotEmpty() }.joinToString(" ")
    val spoken = stringResource(if (t.readout.opens) R.string.a11y_tile else R.string.a11y_tile_static, label, figure)
    val ink = when {
        !fresh -> cs.onSurfaceVariant
        t.hot -> cs.error
        else -> cs.onSurface
    }
    Surface(
        onClick = { onOpen(t.readout) },
        enabled = t.readout.opens,
        shape = MaterialTheme.shapes.large,
        color = cs.surfaceContainerLow,
        modifier = modifier.semantics(mergeDescendants = true) { contentDescription = spoken },
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Sym(icon(t.readout), tint = if (t.hot && fresh) cs.error else cs.onSurfaceVariant, size = 18.dp)
                Spacer(Modifier.width(6.dp))
                Text(label, style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(t.value, style = figureStyle(TILE_FIGURE), color = ink, maxLines = 1)
                if (t.unit.isNotEmpty()) Text(t.unit, style = MaterialTheme.typography.titleSmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 3.dp, bottom = 5.dp))
                if (t.spark.size > 1) {
                    Spacer(Modifier.width(8.dp))
                    val peak = if (t.readout.percent) 100.0 else (t.spark.maxOrNull() ?: 1.0).coerceAtLeast(1.0)
                    Sparkline(t.spark.unit(peak), if (fresh) (if (t.hot) cs.error else cs.primary) else cs.outline, Modifier.weight(1f).height(24.dp).padding(bottom = 6.dp))
                }
            }
            val note = t.noteRes?.let { stringResource(it, t.noteArg.orEmpty()) } ?: t.note
            note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

private const val TILE_DP = 116
private const val TILE_GAP = 8
private const val TILE_FIGURE = 30f

/** A section under a divider, with the page's rhythm around it (28 dp above the content, 4 dp under the rule). */
@Composable
private fun Ruled(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = SECTION_DP.dp)) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(SECTION_DP.dp))
        content()
    }
}

// ---------------------------------------------------------------- hero

@Composable
private fun Hero(host: AppHost, c: Condition, d: Dashboard?, status: Status, tick: Tick) {
    val look = Pulses.of(c)
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val beat = if (status.fresh) tick.view.stats?.seenAtMs ?: 0L else 0L
    Column(Modifier.fillMaxWidth().padding(top = 8.dp).animateContentSize(MaterialTheme.motionScheme.defaultSpatialSpec()), horizontalAlignment = Alignment.CenterHorizontally) {
        Pulse(look, beat, Modifier.size(PULSE_DP.dp)) {
            if (d != null && c.cpu != null) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        CountingFigure(c.cpu.toDouble(), figureStyle(64f), color(look.content))
                        Text("%", style = figureStyle(24f), color = color(look.content), modifier = Modifier.padding(bottom = 12.dp))
                    }
                    Text(stringResource(R.string.live_cpu), style = MaterialTheme.typography.labelLarge, color = color(look.content))
                }
            } else if (look.silhouette != null) {
                Sym(posterIcon(c.headline), tint = color(look.content), size = 64.dp)
            }
        }
        Spacer(Modifier.height(24.dp))
        // The kicker carries the link too: "Right now · Home Wi-Fi · 42 ms".
        val kicker = listOfNotNull(stringResource(if (status.fresh) R.string.live_kicker_now else R.string.live_kicker_last), meta(status, d)).joinToString(" · ")
        Text(kicker, style = MaterialTheme.typography.labelLarge, color = cs.primary)
        Spacer(Modifier.height(8.dp))
        val inSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
        val outSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
        AnimatedContent(targetState = c.headline, transitionSpec = { fadeIn(inSpec) togetherWith fadeOut(outSpec) }, label = "headline") { h ->
            Text(
                stringResource(headline(h)),
                // The verdict reads in plain ink at display size: the pulse's colour already carries the mood.
                style = MaterialTheme.typography.displaySmall,
                color = cs.onSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            lede(c, d, status, tick, ctx),
            // Balanced lines: two even lines instead of a long one and a stray word.
            style = MaterialTheme.typography.bodyLarge.copy(lineBreak = LineBreak.Heading),
            color = cs.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = LEDE_DP.dp),
        )
        action(host, status)?.let { (label, icon, run) ->
            Spacer(Modifier.height(24.dp))
            Button(onClick = run, contentPadding = ButtonDefaults.MediumContentPadding, modifier = Modifier.height(ButtonDefaults.MediumContainerHeight)) {
                Sym(icon, size = 20.dp)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(label), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

/** The one button that helps a state without numbers. */
private fun action(host: AppHost, status: Status): Triple<Int, Int, () -> Unit>? = when (status.kind) {
    StatusKind.REPAIR -> Triple(R.string.btn_pair_again, R.drawable.sym_link) { host.openPairing() }
    StatusKind.OFF_WIFI -> Triple(R.string.btn_wifi, R.drawable.sym_wifi) { host.openWifiSettings() }
    StatusKind.ASLEEP, StatusKind.STALE -> Triple(R.string.btn_find_again, R.drawable.sym_travel_explore) { host.graph.refind() }
    else -> null
}

@Composable
private fun meta(status: Status, d: Dashboard?): String? {
    if (d == null) return null
    return when {
        status.fresh && status.remote -> stringResource(R.string.live_meta_remote, d.latencyMs.toInt())
        status.fresh -> stringResource(R.string.live_meta_home, d.latencyMs.toInt())
        else -> null
    }
}

private fun lede(c: Condition, d: Dashboard?, status: Status, tick: Tick, ctx: android.content.Context): String {
    val cpuPct = c.cpu ?: 0
    val ramPct = c.ram ?: 0
    val first = when (c.headline) {
        Headline.BATTERY -> ctx.getString(R.string.lede_battery, c.battery ?: 0, d?.power?.left ?: ctx.getString(R.string.lede_unknown))
        Headline.HOT, Headline.WARM, Headline.HELD_BACK -> when (c.cause) {
            Cause.CPU_TEMP -> ctx.getString(R.string.lede_cpu_temp, c.cpuTempC ?: 0, cpuPct)
            Cause.GPU_TEMP -> ctx.getString(R.string.lede_hot, c.gpuTempC ?: 0, cpuPct)
            Cause.GPU_THERMAL -> ctx.getString(R.string.lede_gpu_thermal, cpuPct)
            Cause.CPU_CLOCK -> ctx.getString(R.string.lede_held_back, c.clockPct ?: 0, cpuPct)
            Cause.LOAD -> ctx.getString(R.string.lede_load, cpuPct, ramPct)
        }
        Headline.MEMORY -> ctx.getString(R.string.lede_memory, ramPct, d?.ram?.used.orEmpty(), d?.ram?.total.orEmpty())
        Headline.QUIET -> ctx.getString(R.string.lede_quiet, status.sinceLiveMs?.let { Format.age(it) } ?: "–")
        Headline.ASLEEP -> status.sinceLiveMs?.let { ctx.getString(R.string.lede_asleep, Copy.clock(ctx, tick.nowMs - it)) }
            ?: ctx.getString(R.string.lede_asleep_never)
        Headline.OFF_WIFI -> ctx.getString(R.string.lede_off_wifi)
        Headline.REPAIR -> ctx.getString(R.string.poster_repair_body, tick.view.laptop?.name ?: ctx.getString(R.string.laptop_default))
        Headline.LOCKED -> ctx.getString(R.string.poster_locked_body)
        Headline.CONNECTING -> ctx.getString(R.string.lede_connecting)
        else -> ctx.getString(R.string.lede_load, cpuPct, ramPct)
    }
    if (!c.live || c.claudeWorking == 0) return first
    return first + " " + ctx.resources.getQuantityString(R.plurals.lede_claude, c.claudeWorking, c.claudeWorking)
}

/** The string of [h]. */
fun headline(h: Headline): Int = when (h) {
    Headline.IDLING -> R.string.head_idling
    Headline.COOL -> R.string.head_cool
    Headline.WARM -> R.string.head_warm
    Headline.HARD -> R.string.head_hard
    Headline.FLAT_OUT -> R.string.head_flat_out
    Headline.HOT -> R.string.head_hot
    Headline.HELD_BACK -> R.string.head_held_back
    Headline.MEMORY -> R.string.head_memory
    Headline.BATTERY -> R.string.head_battery
    Headline.QUIET -> R.string.head_quiet
    Headline.ASLEEP -> R.string.head_asleep
    Headline.OFF_WIFI -> R.string.head_off_wifi
    Headline.CONNECTING -> R.string.head_connecting
    Headline.REPAIR -> R.string.head_repair
    Headline.LOCKED -> R.string.head_locked
}

@DrawableRes
private fun posterIcon(h: Headline): Int = when (h) {
    Headline.ASLEEP -> R.drawable.sym_bedtime
    Headline.OFF_WIFI -> R.drawable.sym_wifi_off
    Headline.REPAIR -> R.drawable.sym_link
    Headline.LOCKED -> R.drawable.sym_lock
    Headline.QUIET -> R.drawable.sym_schedule
    else -> R.drawable.sym_laptop_windows
}

private const val PULSE_DP = 240
private const val LEDE_DP = 320
private const val SECTION_DP = 28

/** The page's margins: 24 dp at the sides (a little more air than the M3 compact 16 dp), room under the end. */
private val LivePadding = androidx.compose.foundation.layout.PaddingValues(start = 24.dp, end = 24.dp, top = 8.dp, bottom = PILL_ROOM)

// ---------------------------------------------------------------- sections

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Hood(d: Dashboard, fresh: Boolean) {
    val cs = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SectionTitle(stringResource(R.string.sec_hood)) {
            if (d.cores.isNotEmpty()) {
                val busiest = d.cores.maxOrNull()?.roundToInt() ?: 0
                Text(stringResource(R.string.live_cores_caption, busiest), style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            }
        }
        if (d.cores.isNotEmpty()) {
            val busiest = d.cores.maxOrNull()?.roundToInt() ?: 0
            val bar = if (fresh) cs.primary else cs.outline
            val track = cs.secondaryContainer
            val spoken = stringResource(R.string.a11y_cores, d.cores.size, busiest)
            Canvas(Modifier.fillMaxWidth().height(64.dp).semantics { contentDescription = spoken }) {
                // Slim pills, spread across the width: a core is a reading, not a block.
                val n = d.cores.size
                val w = minOf(CORE_W_DP.dp.toPx(), (size.width - 4.dp.toPx() * (n - 1)) / n).coerceAtLeast(1f)
                val step = if (n > 1) (size.width - w) / (n - 1) else 0f
                d.cores.forEachIndexed { i, load ->
                    val x = i * step
                    val h = (size.height * (load / 100).toFloat().coerceIn(0f, 1f)).coerceAtLeast(w.coerceAtMost(6.dp.toPx()))
                    drawRoundRect(track, Offset(x, 0f), Size(w, size.height), CornerRadius(w / 2f))
                    drawRoundRect(if (load >= HOT) cs.error else bar, Offset(x, size.height - h), Size(w, h), CornerRadius(w / 2f))
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            d.os?.let { Stat(stringResource(R.string.fact_os), it) }
            if (d.cores.isNotEmpty()) Stat(stringResource(R.string.live_cores, d.cores.size), d.cpu.ghz?.let { stringResource(R.string.live_ghz, it) } ?: "–")
            d.cpu.procs?.let { Stat(stringResource(R.string.live_procs, it).substringAfter(' ').replaceFirstChar(Char::uppercase), it.toString()) }
            d.ram.swap?.let { Stat(stringResource(R.string.live_swap_label), "${it.roundToInt()}%") }
        }
    }
}

/** A label over a figure, for the hood's facts. */
@Composable
private fun Stat(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Spacer(Modifier.height(2.dp))
        Text(value, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
    }
}

private const val CORE_W_DP = 10
private const val HOT = 85.0

@Composable
private fun SensorsPanel(d: Dashboard) {
    val s = d.sensors
    val cs = MaterialTheme.colorScheme
    val rows = buildList {
        s.cpu?.let { c ->
            add(Triple(stringResource(R.string.sens_cpu), listOfNotNull(c.tempC?.let { "$it°C" }, c.power, c.clockPct?.let { stringResource(R.string.sens_clock_pct, it) }).joinToString(" · ").ifEmpty { "–" }, c.hot))
            if (c.fans.isNotEmpty()) add(Triple(stringResource(R.string.sens_fans), c.fans.joinToString(" · ") { "$it rpm" }, false))
        }
        s.gpu?.let { g -> add(Triple(stringResource(R.string.sens_gpu), listOfNotNull(g.tempC?.let { "$it°C" }, g.power, g.clock).joinToString(" · ").ifEmpty { "–" }, g.hot)) }
        s.battery?.let { b -> add(Triple(stringResource(R.string.sens_battery), listOfNotNull(b.healthPct?.let { stringResource(R.string.sens_health, it) }, b.rate).joinToString(" · ").ifEmpty { "–" }, false)) }
        s.wifi?.let { w -> add(Triple(stringResource(R.string.sens_wifi), listOfNotNull(w.ssid, "${w.signalPct}%", w.band).joinToString(" · "), false)) }
        s.drives.forEach { dr -> add(Triple(stringResource(R.string.sens_drive, dr.mount), stringResource(R.string.sens_drive_free, dr.free, dr.total), dr.full)) }
        s.extras.forEach { e -> add(Triple(e.label, e.value, false)) }
    }
    Column {
        SectionTitle(stringResource(R.string.sec_sensors)) {
            val via = when (s.source) {
                Stats.SensorSource.HWINFO -> R.string.sens_via_hwinfo
                Stats.SensorSource.FILE -> R.string.sens_via_helper
                Stats.SensorSource.KERNEL -> R.string.sens_via_kernel
                Stats.SensorSource.MACOS -> R.string.sens_via_macos
                null -> null
            }
            via?.let { Text(stringResource(it), style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant) }
        }
        Spacer(Modifier.height(4.dp))
        rows.forEachIndexed { i, (label, value, hot) ->
            if (i > 0) HorizontalDivider(color = cs.outlineVariant)
            LedgerRow(label, value, valueColor = if (hot) cs.error else cs.onSurface)
        }
    }
}

@Composable
private fun TopPanel(d: Dashboard) {
    val cs = MaterialTheme.colorScheme
    Column {
        SectionTitle(stringResource(R.string.sec_top))
        Spacer(Modifier.height(4.dp))
        d.top.forEachIndexed { i, p ->
            if (i > 0) HorizontalDivider(color = cs.outlineVariant)
            val spoken = stringResource(R.string.a11y_proc, p.name, p.cpu.roundToInt(), p.memory)
            Row(Modifier.fillMaxWidth().padding(vertical = 14.dp).semantics(mergeDescendants = true) { contentDescription = spoken }, verticalAlignment = Alignment.CenterVertically) {
                // Numbered like a printed list: 01, 02, 03 in the accent.
                Text("%02d".format(i + 1), style = figureStyle(RANK_FIGURE), color = cs.primary, modifier = Modifier.width(40.dp))
                Text(p.name, style = MaterialTheme.typography.bodyLarge, color = cs.onSurface, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${p.cpu.roundToInt()}%", style = MaterialTheme.typography.titleMedium, color = cs.primary, modifier = Modifier.padding(horizontal = 12.dp))
                Text(p.memory, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            }
        }
    }
}

private const val RANK_FIGURE = 20f

/** Claude Code: the page's one colour block, the working count in the cookie, the sessions under it. */
@Composable
private fun ClaudePanel(d: Dashboard) {
    val cs = MaterialTheme.colorScheme
    val c = d.claude
    val working = c.working > 0
    val bg = if (working) cs.tertiaryContainer else cs.surfaceContainer
    val fg = if (working) cs.onTertiaryContainer else cs.onSurface
    val sub = if (working) cs.onTertiaryContainer.copy(alpha = SUB_ALPHA) else cs.onSurfaceVariant
    val spoken = stringResource(R.string.a11y_claude, c.working, c.open)
    Surface(shape = MaterialTheme.shapes.extraLarge, color = bg, modifier = Modifier.fillMaxWidth().padding(top = SECTION_DP.dp).semantics(mergeDescendants = true) { contentDescription = spoken }) {
        Column(Modifier.padding(24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ShapeBadge(if (working) Silhouette.COOKIE_12 else Silhouette.CIRCLE, if (working) cs.tertiary else cs.surfaceContainerHighest, Modifier.size(72.dp)) {
                    Text(c.working.toString(), style = figureStyle(34f), color = if (working) cs.onTertiary else cs.onSurfaceVariant)
                }
                Spacer(Modifier.width(20.dp))
                Column {
                    Text(stringResource(R.string.sec_claude), style = MaterialTheme.typography.labelLarge, color = sub)
                    Text(
                        stringResource(if (working) R.string.live_working else if (c.open == 0) R.string.live_no_sessions else R.string.live_claude_idle),
                        style = MaterialTheme.typography.headlineMedium, color = fg,
                    )
                    if (c.open > 0) Text(stringResource(R.string.live_claude_sub, c.open), style = MaterialTheme.typography.bodyMedium, color = sub)
                }
            }
            if (c.sessions.isNotEmpty()) Spacer(Modifier.height(16.dp))
            c.sessions.forEachIndexed { i, s ->
                if (i > 0 || c.sessions.isNotEmpty()) HorizontalDivider(color = fg.copy(alpha = RULE_ALPHA))
                Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp)) {
                        ShapeBadge(Silhouette.CIRCLE, if (s.working) cs.tertiary else cs.outline, Modifier.size(10.dp))
                    }
                    Spacer(Modifier.width(14.dp))
                    Text(s.project, style = MaterialTheme.typography.bodyLarge, color = fg, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (s.working) stringResource(R.string.live_working) else stringResource(R.string.live_idle, s.idle),
                        style = MaterialTheme.typography.labelLarge, color = if (s.working) cs.tertiary else sub,
                    )
                }
            }
            if (working && c.sessions.isEmpty()) {
                Spacer(Modifier.height(16.dp))
                LoadBar(1f, cs.tertiary, cs.surfaceContainerHighest)
            }
        }
    }
}

private const val SUB_ALPHA = 0.78f
private const val RULE_ALPHA = 0.16f

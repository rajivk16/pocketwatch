package io.github.rajivk16.pocketwatch.ui.app

import io.github.rajivk16.pocketwatch.core.HapticPlan
import io.github.rajivk16.pocketwatch.ui.parts.rememberHaptics
import androidx.annotation.StringRes
import io.github.rajivk16.pocketwatch.ui.state.Readout
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.zIndex
import io.github.rajivk16.pocketwatch.ui.parts.LocalActive
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.ui.graphics.rememberGraphicsLayer
import io.github.rajivk16.pocketwatch.ui.parts.GlassNav
import io.github.rajivk16.pocketwatch.ui.parts.NavEntry
import io.github.rajivk16.pocketwatch.ui.parts.GLASS_BLUR
import io.github.rajivk16.pocketwatch.ui.parts.GlassState
import io.github.rajivk16.pocketwatch.ui.parts.glassBackdrop
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumFlexibleTopAppBar
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.rajivk16.pocketwatch.AppGraph
import io.github.rajivk16.pocketwatch.R
import io.github.rajivk16.pocketwatch.data.LaptopRepository
import io.github.rajivk16.pocketwatch.data.LaptopView
import io.github.rajivk16.pocketwatch.ui.parts.StatusChip
import io.github.rajivk16.pocketwatch.ui.parts.Sym
import io.github.rajivk16.pocketwatch.ui.parts.animationsOn
import io.github.rajivk16.pocketwatch.ui.state.Statuses
import io.github.rajivk16.pocketwatch.ui.state.Tab
import io.github.rajivk16.pocketwatch.ui.state.TabState
import kotlinx.coroutines.delay

/** A question to confirm before something that cannot be undone. */
data class Confirm(val kicker: String, val title: String, val body: String, val yes: String, val onYes: () -> Unit)

/** What screens may ask of the activity. */
interface AppHost {
    /** The process's graph. */
    val graph: AppGraph

    /** True while the phone is on Wi-Fi. */
    val onWifi: Boolean

    /** Opens the system Wi-Fi panel. */
    fun openWifiSettings()

    /** Opens pairing over the app (pair again, pair from an empty state). */
    fun openPairing()

    /** This phone was forgotten: back to first-run pairing. */
    fun unpaired()

    /** Asks before [c]'s action. */
    fun confirm(c: Confirm)

    /** A short message. */
    fun toast(@StringRes text: Int)
}

/** The repository's view and the time, refreshed on every change and once a second (ages and stamps move on). */
data class Tick(val view: LaptopView, val nowMs: Long)

/** The live [Tick] for a screen. */
@Composable
fun rememberTick(graph: AppGraph): Tick {
    var tick by remember { mutableStateOf(Tick(graph.repository.view(), graph.clock.nowMs())) }
    DisposableEffect(graph) {
        val l = LaptopRepository.Listener { v -> tick = Tick(v, graph.clock.nowMs()) }
        graph.repository.addListener(l)
        onDispose { graph.repository.removeListener(l) }
    }
    LaunchedEffect(graph) {
        while (true) {
            delay(TICK_MS)
            tick = Tick(graph.repository.view(), graph.clock.nowMs())
        }
    }
    return tick
}

private const val TICK_MS = 1_000L

/** One tab's label and its two symbols (outlined when not selected, filled when it is: M3 navigation). */
private data class TabItem(val tab: Tab, @StringRes val label: Int, val outline: Int, val filled: Int)

private val TABS = listOf(
    TabItem(Tab.LIVE, R.string.tab_live, R.drawable.sym_monitor_heart_outline, R.drawable.sym_monitor_heart),
    TabItem(Tab.WIDGETS, R.string.tab_widgets, R.drawable.sym_widgets_outline, R.drawable.sym_widgets),
    TabItem(Tab.ACTIONS, R.string.tab_actions, R.drawable.sym_bolt_outline, R.drawable.sym_bolt),
    TabItem(Tab.LAPTOP, R.string.tab_laptop, R.drawable.sym_laptop_windows_outline, R.drawable.sym_laptop_windows),
)

/**
 * The app once paired: the M3 Expressive medium flexible top app bar (the laptop's name, the status chip), the
 * four tabs under the glass pill (a rail on wide windows), switching with a fade-through.
 */
@Composable
fun Shell(host: AppHost, tabs: TabState, onTab: (Tab) -> Unit) {
    val tick = rememberTick(host.graph)
    val status = Statuses.of(tick.view, tick.nowMs)
    val haptics = rememberHaptics()
    val select: (Tab) -> Unit = { t -> if (t != tabs.current) haptics.play(HapticPlan.Feel.TICK); onTab(t) }
    // The detail screen over the tabs; `last` keeps it drawn while it closes.
    var detail by remember { mutableStateOf<Readout?>(null) }
    var last by remember { mutableStateOf<Readout?>(null) }
    SharedTransitionLayout {
        CompositionLocalProvider(LocalShared provides this) {
            Box(Modifier.fillMaxSize()) {
                ShellBody(host, tabs, tick, status, detail, select, open = { detail = it; last = it }, modifier = if (detail != null) Modifier.offShow() else Modifier)
                AnimatedVisibility(visible = detail != null, enter = fadeIn(), exit = fadeOut()) {
                    val r = detail ?: last
                    if (r != null) DetailScreen(host, tick, r, onClose = { detail = null }, modifier = Modifier.tileTransform(r, this))
                }
            }
        }
    }
}

@Composable
private fun ShellBody(
    host: AppHost,
    tabs: TabState,
    tick: Tick,
    status: io.github.rajivk16.pocketwatch.ui.state.Status,
    detail: Readout?,
    select: (Tab) -> Unit,
    open: (Readout) -> Unit,
    modifier: Modifier,
) {
    val wide = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() } >= WIDE_DP.dp
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    val name = tick.view.stats?.host?.takeIf { it.isNotBlank() } ?: tick.view.laptop?.name ?: stringResource(R.string.laptop_default)
    Scaffold(
        modifier = modifier.fillMaxSize().nestedScroll(scroll.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            MediumFlexibleTopAppBar(
                title = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                subtitle = {
                    Text(stringResource(R.string.shell_kicker), maxLines = 1)
                },
                actions = { StatusChip(status, Modifier.padding(end = 12.dp)) },
                scrollBehavior = scroll,
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface, scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer),
            )
        },
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
    ) { padding ->
        // No bar at the bottom: the content runs to the edge and the glass pill floats over it (DESIGN "Glass pill").
        Row(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
            if (wide) {
                NavigationRail(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                    Spacer(Modifier.height(12.dp))
                    TABS.forEach { t ->
                        val selected = tabs.current == t.tab
                        NavigationRailItem(selected = selected, onClick = { select(t.tab) }, icon = { Sym(if (selected) t.filled else t.outline) }, label = { Text(stringResource(t.label)) })
                    }
                }
            }
            val glass = remember { GlassState() }
            val frost = rememberGraphicsLayer()
            val blurPx = with(LocalDensity.current) { GLASS_BLUR.toPx() }
            Box(Modifier.weight(1f).fillMaxSize()) {
            Box(Modifier.fillMaxSize().then(if (wide) Modifier else Modifier.glassBackdrop(glass, frost, blurPx, MaterialTheme.colorScheme.surface))) {
                Tabs(host, tick, tabs.current, detail, open)
            }
            if (!wide) {
                val entries = TABS.map { NavEntry(stringResource(it.label), it.outline, it.filled) }
                GlassNav(
                    entries,
                    selected = TABS.indexOfFirst { it.tab == tabs.current },
                    onSelect = { select(TABS[it].tab) },
                    glass = glass,
                    modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 16.dp),
                )
            }
            }
        }
    }
}

/**
 * The four tabs, kept alive once built (DESIGN "Tab switch"): switching is M3's top-level transition, a fade-through,
 * done on layers only, so no screen is built in the frame you tap. The others are warmed up shortly after the app
 * opens. A tab off show is paused ([LocalActive]: no idle motion), frozen (it keeps its last [Tick], so it does not
 * recompose), hidden from screen readers and closed to touch; each keeps its scroll position.
 */
@Composable
private fun Tabs(host: AppHost, tick: Tick, current: Tab, opened: Readout?, onOpen: (Readout) -> Unit) {
    val built = remember { mutableStateListOf(current) }
    if (current !in built) built += current
    LaunchedEffect(Unit) {
        delay(WARM_MS)
        Tab.entries.forEach { if (it !in built) built += it }
    }
    built.forEach { t ->
        key(t) {
            val shown = t == current
            var last by remember { mutableStateOf(tick) }
            if (shown) SideEffect { last = tick }
            val use = if (shown) tick else last
            val motion = animationsOn()
            // Fade-through: the old tab fades out fast; the new one fades in and settles up from 96%.
            val alpha = remember { Animatable(if (shown) 1f else 0f) }
            val scale = remember { Animatable(1f) }
            val fadeIn = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
            val fadeOut = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
            val settle = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
            LaunchedEffect(shown) {
                if (!motion) {
                    alpha.snapTo(if (shown) 1f else 0f)
                    scale.snapTo(1f)
                    return@LaunchedEffect
                }
                if (shown) {
                    scale.snapTo(ENTER_SCALE)
                    launch { scale.animateTo(1f, settle) }
                    alpha.animateTo(1f, fadeIn)
                } else {
                    alpha.animateTo(0f, fadeOut)
                }
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .zIndex(if (shown) 1f else 0f)
                    .graphicsLayer {
                        this.alpha = alpha.value
                        scaleX = scale.value
                        scaleY = scale.value
                    }
                    .then(if (shown) Modifier else Modifier.offShow()),
                contentAlignment = Alignment.TopCenter,
            ) {
                CompositionLocalProvider(LocalActive provides shown) {
                    when (t) {
                        Tab.LIVE -> LiveScreen(host, use, opened, onOpen)
                        Tab.WIDGETS -> WidgetsScreen(host, use)
                        Tab.ACTIONS -> ActionsScreen(host, use)
                        Tab.LAPTOP -> LaptopScreen(host, use)
                    }
                }
            }
        }
    }
}

/** A tab off show: silent to screen readers and closed to touch (events are taken before its content sees them). */
private fun Modifier.offShow(): Modifier = clearAndSetSemantics {}.pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
    }
}

private const val WARM_MS = 700L
private const val ENTER_SCALE = 0.96f

/** Room the floating pill needs under the last item: its height, its float and the gesture bar. */
val PILL_ROOM = 136.dp

/** Content padding of every tab: the M3 compact margin (16 dp) and room under the last item for the glass pill. */
val ScreenPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = PILL_ROOM)

/** Vertical rhythm between groups. */
val Gap = Arrangement.spacedBy(12.dp)

private const val WIDE_DP = 600

package io.github.rajivk16.pocketwatch.ui.app

import io.github.rajivk16.pocketwatch.core.HapticPlan
import io.github.rajivk16.pocketwatch.ui.parts.rememberHaptics
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.rajivk16.pocketwatch.ActionArm
import io.github.rajivk16.pocketwatch.R
import io.github.rajivk16.pocketwatch.service.LiveService
import io.github.rajivk16.pocketwatch.theme.Silhouette
import io.github.rajivk16.pocketwatch.ui.parts.Panel
import io.github.rajivk16.pocketwatch.ui.parts.ShapeBadge
import io.github.rajivk16.pocketwatch.ui.parts.Sym
import io.github.rajivk16.pocketwatch.ui.parts.animationsOn
import io.github.rajivk16.pocketwatch.ui.state.ActionRow
import io.github.rajivk16.pocketwatch.ui.state.ActionsEmpty
import io.github.rajivk16.pocketwatch.ui.state.ActionsModels
import io.github.rajivk16.pocketwatch.ui.state.RunPanel
import io.github.rajivk16.pocketwatch.ui.state.RunPhase
import io.github.rajivk16.pocketwatch.ui.state.Trigger
import io.github.rajivk16.pocketwatch.ui.theme.Code

/**
 * Actions: the laptop's allowlisted clean-ups as cards. One tap arms (the button turns error, squares off and a
 * wavy line drains over 4 s), the second runs it; the run panel follows the run with its output.
 */
@Composable
fun ActionsScreen(host: AppHost, tick: Tick) {
    val ctx = LocalContext.current
    val graph = host.graph
    var starting by remember { mutableStateOf<String?>(null) }
    var startingAt by remember { mutableLongStateOf(0L) }
    var armTick by remember { mutableLongStateOf(0L) }
    // Fresh list and run state from the laptop, off the main thread.
    LaunchedEffect(Unit) {
        if (!graph.repository.isPaired) return@LaunchedEffect
        Thread({
            graph.agent.actions().valueOrNull()?.let(graph::onActions)
            graph.actionRunner.refresh()
        }, FETCH_THREAD).start()
    }
    if (starting != null && (tick.view.run?.running == true || tick.nowMs - startingAt > STARTING_MS)) starting = null
    // A tap re-reads the arm at once; the one-second tick lets an unanswered arm expire.
    val armed = remember(armTick, tick) { graph.actionArm.armed() }
    val model = ActionsModels.of(tick.view, armed, tick.nowMs, starting)
    val haptics = rememberHaptics()
    LazyColumn(Modifier.fillMaxWidth(), contentPadding = ScreenPadding, verticalArrangement = Gap) {
        item(key = "head") { Header() }
        model.run?.let { r -> item(key = "run") { RunCard(r) { Thread({ graph.actionRunner.cancel() }, CANCEL_THREAD).start() } } }
        model.empty?.let { e -> item(key = "empty") { Empty(e) { host.openPairing() } } }
        items(model.rows, key = { it.action.id }) { row ->
            ActionCard(row, Modifier.animateItem()) {
                if (graph.actionArm.tap(row.action.id)) {
                    haptics.play(HapticPlan.Feel.CONFIRM)
                    starting = row.action.id
                    startingAt = graph.clock.nowMs()
                    LiveService.runAction(ctx, row.action.id)
                } else {
                    haptics.play(HapticPlan.Feel.THRESHOLD)
                }
                armTick = graph.clock.nowMs()
            }
        }
        item(key = "rule") {
            Text(stringResource(R.string.actions_rule), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp))
        }
    }
}

private const val STARTING_MS = 6_000L
private const val FETCH_THREAD = "actions-fetch"
private const val CANCEL_THREAD = "actions-cancel"

@Composable
private fun Header() {
    val cs = MaterialTheme.colorScheme
    val legend = stringResource(R.string.actions_legend_a11y)
    Column(Modifier.padding(top = 4.dp)) {
        Text(stringResource(R.string.actions_lede), style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        Row(Modifier.semantics(mergeDescendants = true) { contentDescription = legend }, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Step(R.string.actions_step1_n, R.string.actions_step1, cs.secondaryContainer, cs.onSecondaryContainer, Silhouette.CIRCLE)
            Step(R.string.actions_step2_n, R.string.actions_step2, cs.errorContainer, cs.onErrorContainer, Silhouette.SQUARE)
        }
    }
}

@Composable
private fun Step(n: Int, text: Int, bg: Color, fg: Color, shape: Silhouette) {
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.padding(start = 6.dp, end = 14.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            ShapeBadge(shape, bg, Modifier.size(26.dp)) { Text(stringResource(n), style = MaterialTheme.typography.labelLargeEmphasized, color = fg) }
            Spacer(Modifier.width(8.dp))
            Text(stringResource(text), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

/** One action: a shape badge for its kind, its words, and the M3 button that arms, then runs. */
@Composable
private fun ActionCard(row: ActionRow, modifier: Modifier, onTap: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val a = row.action
    val armed = row.trigger == Trigger.ARMED
    val drain = remember(a.id) { Animatable(1f) }
    LaunchedEffect(armed) {
        if (armed) {
            drain.snapTo(1f)
            drain.animateTo(0f, tween(ActionArm.ARM_MS.toInt(), easing = LinearEasing))
        } else {
            drain.snapTo(1f)
        }
    }
    val container by animateColorAsState(if (armed) cs.errorContainer else cs.surfaceContainer, MaterialTheme.motionScheme.defaultEffectsSpec(), label = "action.bg")
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, color = container) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                val ai = row.ai
                ShapeBadge(Silhouette.CIRCLE, if (ai) cs.tertiaryContainer else cs.secondaryContainer, Modifier.size(48.dp)) {
                    Sym(if (ai) R.drawable.sym_auto_awesome else R.drawable.sym_cleaning_services, tint = if (ai) cs.onTertiaryContainer else cs.onSecondaryContainer, size = 24.dp)
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(a.label, style = MaterialTheme.typography.titleLarge, color = if (armed) cs.onErrorContainer else cs.onSurface)
                    if (a.desc.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(a.desc, style = MaterialTheme.typography.bodyMedium, color = if (armed) cs.onErrorContainer else cs.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(8.dp))
                    val meta = (a.model ?: stringResource(R.string.action_kind_script)) + " · " +
                        if (a.model != null) stringResource(R.string.action_meta_minutes, a.minutes) else stringResource(R.string.action_meta_seconds)
                    Surface(shape = CircleShape, color = if (ai) cs.tertiaryContainer.copy(alpha = 0.6f) else cs.surfaceContainerHighest) {
                        Text(meta, style = MaterialTheme.typography.labelMedium, color = if (ai) cs.onTertiaryContainer else cs.onSurfaceVariant, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            RunButton(row, onTap)
            AnimatedVisibility(armed, enter = expandVertically(MaterialTheme.motionScheme.fastSpatialSpec()) + fadeIn(), exit = shrinkVertically(MaterialTheme.motionScheme.fastSpatialSpec()) + fadeOut()) {
                LinearWavyProgressIndicator(progress = { drain.value }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp), color = cs.error, trackColor = cs.error.copy(alpha = 0.2f))
            }
        }
    }
}

@Composable
private fun RunButton(row: ActionRow, onTap: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val (label, enabled) = when (row.trigger) {
        Trigger.READY -> R.string.action_run to true
        Trigger.ARMED -> R.string.action_again to true
        Trigger.STARTING -> R.string.action_starting to false
        Trigger.RUNNING -> R.string.action_running to false
        Trigger.WAIT -> R.string.action_wait to false
        Trigger.OFFLINE -> R.string.action_offline to false
        Trigger.UNAVAILABLE -> R.string.action_needs_claude to false
    }
    val armed = row.trigger == Trigger.ARMED
    // Round when ready, squarer when armed (M3: selected buttons change shape), on the fast spatial spring.
    val corner by animateDpAsState(if (armed) 16.dp else 28.dp, MaterialTheme.motionScheme.fastSpatialSpec(), label = "run.corner")
    val text = stringResource(label)
    val spoken = stringResource(R.string.a11y_action, row.action.label, text)
    Button(
        onClick = onTap,
        enabled = enabled,
        shape = RoundedCornerShape(corner),
        colors = if (armed) ButtonDefaults.buttonColors(containerColor = cs.error, contentColor = cs.onError) else ButtonDefaults.buttonColors(),
        modifier = Modifier.fillMaxWidth().height(ButtonDefaults.MediumContainerHeight).semantics {
            contentDescription = spoken
            liveRegion = LiveRegionMode.Polite
        },
        contentPadding = ButtonDefaults.MediumContentPadding,
    ) {
        when (row.trigger) {
            Trigger.STARTING, Trigger.RUNNING -> {
                LoadingIndicator(Modifier.size(24.dp), color = cs.onSurface.copy(alpha = 0.6f))
                Spacer(Modifier.width(10.dp))
            }
            Trigger.READY, Trigger.ARMED -> {
                Sym(R.drawable.sym_play_arrow, size = 22.dp)
                Spacer(Modifier.width(8.dp))
            }
            else -> Unit
        }
        Text(text, style = MaterialTheme.typography.titleMediumEmphasized, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The current or last run: its phase, a wavy line while it runs, the latest lines of output, Cancel. */
@Composable
private fun RunCard(r: RunPanel, onCancel: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val (phase, tint) = when (r.phase) {
        RunPhase.RUNNING -> R.string.run_running to cs.primary
        RunPhase.DONE -> R.string.run_done to cs.primary
        RunPhase.FAILED -> R.string.run_failed to cs.error
        RunPhase.CANCELLED -> R.string.run_cancelled to cs.onSurfaceVariant
        RunPhase.TIMED_OUT -> R.string.run_timeout to cs.error
    }
    Panel(emphasis = true) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (r.phase == RunPhase.RUNNING && animationsOn()) {
                LoadingIndicator(Modifier.size(40.dp), color = cs.primary)
            } else {
                ShapeBadge(Silhouette.CIRCLE, if (r.phase == RunPhase.DONE) cs.primaryContainer else cs.errorContainer, Modifier.size(40.dp)) {
                    Sym(if (r.phase == RunPhase.DONE) R.drawable.sym_check else R.drawable.sym_error, tint = if (r.phase == RunPhase.DONE) cs.onPrimaryContainer else cs.onErrorContainer, size = 20.dp)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.run_latest) + " · " + stringResource(phase), style = MaterialTheme.typography.labelLargeEmphasized, color = tint)
                Text(r.label, style = MaterialTheme.typography.titleLarge, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (r.phase == RunPhase.RUNNING) LinearWavyProgressIndicator(Modifier.fillMaxWidth(), color = cs.primary, trackColor = cs.secondaryContainer)
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .background(cs.surfaceContainerHighest, MaterialTheme.shapes.large)
                .padding(14.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            val lines = r.tail.ifEmpty { listOf(stringResource(if (r.phase == RunPhase.RUNNING) R.string.run_waiting else R.string.run_no_output)) }
            Text(lines.joinToString("\n"), fontFamily = Code, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
        r.summary?.takeIf { it.trim() != r.tail.lastOrNull()?.trim() && it.trim() != r.tail.joinToString(" ").trim() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = cs.onSurface) }
        if (r.cancellable) {
            OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.outlinedButtonColors(contentColor = cs.error)) {
                Sym(R.drawable.sym_stop, size = 18.dp)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.run_cancel))
            }
        }
    }
}

@Composable
private fun Empty(e: ActionsEmpty, onPair: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val (title, body, shape) = when (e) {
        ActionsEmpty.UNPAIRED -> Triple(R.string.actions_empty_unpaired_title, R.string.actions_empty_unpaired, Silhouette.CIRCLE)
        ActionsEmpty.WAITING -> Triple(R.string.actions_empty_waiting_title, R.string.actions_empty_waiting, Silhouette.CIRCLE)
        ActionsEmpty.NONE -> Triple(R.string.actions_empty_none_title, R.string.actions_empty_none, Silhouette.CIRCLE)
    }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (e == ActionsEmpty.WAITING) LoadingIndicator(Modifier.size(64.dp), color = cs.secondary) else {
                ShapeBadge(shape, cs.secondaryContainer, Modifier.size(64.dp)) { Sym(R.drawable.sym_bolt, tint = cs.onSecondaryContainer, size = 28.dp) }
            }
            Spacer(Modifier.width(16.dp))
            Column {
                Text(stringResource(title), style = MaterialTheme.typography.titleLarge, color = cs.onSurface)
                Text(stringResource(body), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            }
        }
        if (e == ActionsEmpty.UNPAIRED) Button(onClick = onPair, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.btn_pair)) }
    }
}

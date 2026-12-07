package io.github.rajivk16.pocketwatch.ui.app

import io.github.rajivk16.pocketwatch.core.HapticPlan
import io.github.rajivk16.pocketwatch.ui.parts.rememberHaptics
import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.rajivk16.pocketwatch.R
import io.github.rajivk16.pocketwatch.model.PairingOffer
import io.github.rajivk16.pocketwatch.net.AddressProbe
import io.github.rajivk16.pocketwatch.net.ProbeResult
import io.github.rajivk16.pocketwatch.theme.Silhouette
import io.github.rajivk16.pocketwatch.ui.parts.LoadingShapes
import io.github.rajivk16.pocketwatch.ui.parts.MorphBadge
import io.github.rajivk16.pocketwatch.ui.parts.ShapeBadge
import io.github.rajivk16.pocketwatch.ui.parts.Sym
import io.github.rajivk16.pocketwatch.ui.parts.animationsOn
import io.github.rajivk16.pocketwatch.ui.state.PairEvent
import io.github.rajivk16.pocketwatch.ui.state.PairFailure
import io.github.rajivk16.pocketwatch.ui.state.PairPhase
import io.github.rajivk16.pocketwatch.ui.state.PairScreen
import io.github.rajivk16.pocketwatch.ui.state.PairingModel
import io.github.rajivk16.pocketwatch.ui.theme.Code
import io.github.rajivk16.pocketwatch.ui.theme.LocalLook
import io.github.rajivk16.pocketwatch.ui.theme.figureStyle
import kotlinx.coroutines.delay

/**
 * Pairing, first run and again: find the laptop by itself, pair with one tap, compare the four-digit code (hero
 * moment 2: each digit lands in its own shape; on approval the four become one), with QR and address fallbacks.
 */
@Composable
fun PairingScreen(controller: PairingController, model: PairingModel, closable: Boolean, onClose: () -> Unit, openWifi: () -> Unit) {
    val screen = model.screen()
    val canBack = model.phase.let { it is PairPhase.Asking || it is PairPhase.Confirming || it is PairPhase.Failed }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (canBack) {
                    IconButton(onClick = { controller.send(PairEvent.Back) }) { Sym(R.drawable.sym_arrow_back, description = stringResource(R.string.pair_back)) }
                } else if (closable) {
                    IconButton(onClick = onClose) { Sym(R.drawable.sym_close, description = stringResource(R.string.pair_close)) }
                } else {
                    Spacer(Modifier.size(48.dp))
                }
                Spacer(Modifier.weight(1f))
                StepChip(screen)
                Spacer(Modifier.width(8.dp))
            }
            val scaleSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
            AnimatedContent(
                targetState = screen,
                contentKey = { it::class },
                // M3 fade through: the old step leaves first, the new one arrives after it, so the two never overlap.
                transitionSpec = {
                    (fadeIn(tween(FADE_IN_MS, delayMillis = FADE_OUT_MS)) + scaleIn(scaleSpec, initialScale = 0.92f)) togetherWith fadeOut(tween(FADE_OUT_MS))
                },
                modifier = Modifier.weight(1f),
                label = "pairing",
            ) { s ->
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    when (s) {
                        PairScreen.AskPermission -> Poster(Silhouette.COOKIE_12, R.drawable.sym_radar, R.string.pair_perm_title, stringResource(R.string.pair_perm_body)) {
                            Button(onClick = { controller.requestPermission() }, modifier = Modifier.fillMaxWidth().height(ButtonDefaults.MediumContainerHeight)) { Text(stringResource(R.string.pair_perm_allow)) }
                        }
                        PairScreen.PermissionRefused -> Poster(Silhouette.PIXEL_TRIANGLE, R.drawable.sym_lock, R.string.pair_refused_title, stringResource(R.string.pair_refused_body), alarm = true) {
                            Button(onClick = { controller.requestPermission() }, modifier = Modifier.fillMaxWidth().height(ButtonDefaults.MediumContainerHeight)) { Text(stringResource(R.string.pair_perm_allow)) }
                        }
                        PairScreen.OffWifi -> Poster(Silhouette.PIXEL_CIRCLE, R.drawable.sym_wifi_off, R.string.pair_wifi_title, stringResource(R.string.pair_wifi_body)) {
                            Button(onClick = openWifi, modifier = Modifier.fillMaxWidth().height(ButtonDefaults.MediumContainerHeight)) { Text(stringResource(R.string.btn_wifi)) }
                        }
                        is PairScreen.Looking -> {
                            Looking(s.slow)
                            Fallbacks(controller)
                        }
                        is PairScreen.Found -> {
                            Found(s.offers, s.selected, controller)
                            Fallbacks(controller)
                        }
                        is PairScreen.Asking -> Poster(null, 0, R.string.pair_asking_title, stringResource(R.string.pair_asking_body, s.offer.name)) {
                            TextButton(onClick = { controller.send(PairEvent.Back) }) { Text(stringResource(R.string.pair_cancel)) }
                        }
                        is PairScreen.Confirming -> Confirming(s.offer.name, s.code, s.sinceMs) { controller.send(PairEvent.Back) }
                        is PairScreen.Paired -> Paired(s.name)
                        is PairScreen.Failed -> Failed(s.phase, controller)
                    }
                }
            }
        }
    }
}

@Composable
private fun StepChip(s: PairScreen) {
    val cs = MaterialTheme.colorScheme
    val (text, alarm) = when (s) {
        is PairScreen.Confirming, is PairScreen.Asking -> R.string.pair_stamp_second to false
        is PairScreen.Paired -> R.string.pair_stamp_done to false
        is PairScreen.Failed, PairScreen.PermissionRefused -> R.string.pair_stamp_failed to true
        PairScreen.OffWifi -> R.string.pair_stamp_wifi to true
        else -> R.string.pair_stamp_first to false
    }
    Surface(shape = CircleShape, color = if (alarm) cs.errorContainer else cs.secondaryContainer) {
        Text(stringResource(text), style = MaterialTheme.typography.labelLargeEmphasized, color = if (alarm) cs.onErrorContainer else cs.onSecondaryContainer, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
    }
}

/** A state with one big shape (or the loading indicator when [shape] is null), a title, words and actions. */
@Composable
private fun Poster(shape: Silhouette?, icon: Int, title: Int, body: String, alarm: Boolean = false, actions: @Composable () -> Unit = {}) {
    val cs = MaterialTheme.colorScheme
    Spacer(Modifier.height(24.dp))
    if (shape == null) {
        ContainedLoadingIndicator(Modifier.size(144.dp), indicatorColor = cs.onPrimaryContainer, containerColor = cs.primaryContainer, polygons = LoadingShapes)
    } else {
        ShapeBadge(shape, if (alarm) cs.errorContainer else cs.primaryContainer, Modifier.size(160.dp)) {
            Sym(icon, tint = if (alarm) cs.onErrorContainer else cs.onPrimaryContainer, size = 64.dp)
        }
    }
    Spacer(Modifier.height(28.dp))
    Text(stringResource(title), style = MaterialTheme.typography.headlineLargeEmphasized, color = if (alarm) cs.error else cs.onSurface, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
    Spacer(Modifier.height(12.dp))
    Text(body, style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant, textAlign = TextAlign.Center)
    Spacer(Modifier.height(28.dp))
    actions()
}

@Composable
private fun Looking(slow: Boolean) {
    val cs = MaterialTheme.colorScheme
    val signature = LocalLook.current.theme.signature
    Spacer(Modifier.height(24.dp))
    Box(contentAlignment = Alignment.Center) {
        ShapeBadge(signature, cs.surfaceContainerHigh, Modifier.size(200.dp))
        LoadingIndicator(Modifier.size(120.dp), color = cs.primary, polygons = LoadingShapes)
    }
    Spacer(Modifier.height(28.dp))
    Text(stringResource(R.string.pair_looking_title), style = MaterialTheme.typography.headlineLargeEmphasized, color = cs.onSurface, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
    Spacer(Modifier.height(12.dp))
    Text(stringResource(if (slow) R.string.pair_looking_slow else R.string.pair_looking_body), style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant, textAlign = TextAlign.Center)
    Spacer(Modifier.height(28.dp))
}

@Composable
private fun Found(offers: List<PairingOffer>, selected: PairingOffer?, controller: PairingController) {
    val cs = MaterialTheme.colorScheme
    Spacer(Modifier.height(16.dp))
    ShapeBadge(Silhouette.SUNNY, cs.primaryContainer, Modifier.size(112.dp)) { Sym(R.drawable.sym_laptop_windows, tint = cs.onPrimaryContainer, size = 48.dp) }
    Spacer(Modifier.height(24.dp))
    Text(stringResource(if (offers.size == 1) R.string.pair_found_one else R.string.pair_found_many), style = MaterialTheme.typography.headlineLargeEmphasized, color = cs.onSurface, modifier = Modifier.semantics { heading() })
    Spacer(Modifier.height(8.dp))
    Text(stringResource(R.string.pair_found_body), style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant, textAlign = TextAlign.Center)
    Spacer(Modifier.height(20.dp))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        offers.forEach { o ->
            val on = selected?.fingerprint == o.fingerprint
            val meta = pluralStringResource(R.plurals.pair_offer_meta, o.pairedCount, o.host, o.pairedCount)
            val spoken = stringResource(R.string.a11y_offer, o.name, meta)
            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                color = if (on) cs.secondaryContainer else cs.surfaceContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (on) Modifier.border(2.dp, cs.primary, MaterialTheme.shapes.extraLarge) else Modifier)
                    .selectable(on, role = Role.RadioButton) { controller.send(PairEvent.Select(o.fingerprint)) }
                    .semantics(mergeDescendants = true) { contentDescription = spoken },
            ) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    ShapeBadge(if (on) Silhouette.COOKIE_9 else Silhouette.CIRCLE, if (on) cs.primary else cs.surfaceContainerHighest, Modifier.size(44.dp)) {
                        Sym(R.drawable.sym_laptop_windows, tint = if (on) cs.onPrimary else cs.onSurfaceVariant, size = 22.dp)
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(o.name, style = MaterialTheme.typography.titleMediumEmphasized, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(meta, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                    if (on) Sym(R.drawable.sym_check_circle, tint = cs.primary)
                }
            }
        }
    }
    Spacer(Modifier.height(20.dp))
    Button(
        onClick = { controller.send(PairEvent.Pair) },
        enabled = selected != null,
        modifier = Modifier.fillMaxWidth().height(ButtonDefaults.LargeContainerHeight),
        contentPadding = ButtonDefaults.LargeContentPadding,
    ) {
        Text(selected?.let { stringResource(R.string.pair_with, it.name) } ?: stringResource(R.string.pair_choose), style = MaterialTheme.typography.titleLargeEmphasized, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Spacer(Modifier.height(16.dp))
}

/** The shapes the four code digits land in. */
private val DIGIT_SHAPES = listOf(Silhouette.COOKIE_9, Silhouette.SUNNY, Silhouette.CLOVER_4, Silhouette.PUFFY)

/** Hero moment 2: the code, each digit in its own shape, landing one after another; and the wait for Yes. */
@Composable
private fun Confirming(name: String, code: String, sinceMs: Long, onCancel: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Spacer(Modifier.height(16.dp))
    Text(stringResource(R.string.pair_code_title), style = MaterialTheme.typography.headlineLargeEmphasized, color = cs.onSurface, modifier = Modifier.semantics { heading() })
    Spacer(Modifier.height(8.dp))
    Text(stringResource(R.string.pair_code_body, name), style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant, textAlign = TextAlign.Center)
    Spacer(Modifier.height(32.dp))
    val spoken = stringResource(R.string.a11y_code, code.toCharArray().joinToString(" "))
    val containers = listOf(cs.primaryContainer, cs.tertiaryContainer, cs.secondaryContainer, cs.primaryContainer)
    val contents = listOf(cs.onPrimaryContainer, cs.onTertiaryContainer, cs.onSecondaryContainer, cs.onPrimaryContainer)
    Row(Modifier.semantics(mergeDescendants = true) { contentDescription = spoken }, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        code.forEachIndexed { i, ch ->
            val land = remember(code) { Animatable(if (animationsOn()) 0f else 1f) }
            val spring = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
            LaunchedEffect(code) {
                delay(STAGGER_MS * i)
                land.animateTo(1f, spring)
            }
            ShapeBadge(DIGIT_SHAPES[i % DIGIT_SHAPES.size], containers[i % containers.size], Modifier.size(72.dp).graphicsLayer {
                scaleX = 0.6f + 0.4f * land.value
                scaleY = 0.6f + 0.4f * land.value
                alpha = land.value.coerceIn(0f, 1f)
                rotationZ = (1f - land.value) * -30f
            }) {
                Text(ch.toString(), style = figureStyle(40f), color = contents[i % contents.size])
            }
        }
    }
    Spacer(Modifier.height(36.dp))
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(sinceMs) {
        while (true) {
            now = SystemClock.elapsedRealtime()
            delay(TICK)
        }
    }
    val left = ((WINDOW_MS - (now - sinceMs)).coerceAtLeast(0) / 1000).toInt()
    LinearWavyProgressIndicator(progress = { left * 1000f / WINDOW_MS }, modifier = Modifier.fillMaxWidth(), color = cs.primary, trackColor = cs.secondaryContainer)
    Spacer(Modifier.height(10.dp))
    Text(stringResource(R.string.pair_wait, left / 60, left % 60), style = MaterialTheme.typography.labelLargeEmphasized, color = cs.onSurfaceVariant)
    Spacer(Modifier.height(24.dp))
    TextButton(onClick = onCancel) { Text(stringResource(R.string.pair_cancel)) }
}

private const val STAGGER_MS = 90L

/** Fade through (M3 transitions, legacy durations short 3 and medium 1). */
private const val FADE_OUT_MS = 90
private const val FADE_IN_MS = 210
private const val WINDOW_MS = 90_000L
private const val TICK = 250L

/** Approved: one shape grows from the code into a circle around a check. */
@Composable
private fun Paired(name: String) {
    val cs = MaterialTheme.colorScheme
    val morph = remember { Animatable(if (animationsOn()) 0f else 1f) }
    val spring = MaterialTheme.motionScheme.slowSpatialSpec<Float>()
    val haptics = rememberHaptics()
    LaunchedEffect(Unit) {
        haptics.play(HapticPlan.Feel.CONFIRM)
        morph.animateTo(1f, spring)
    }
    Spacer(Modifier.height(48.dp))
    MorphBadge(Silhouette.COOKIE_9, Silhouette.CIRCLE, morph.value, cs.primary, Modifier.size(180.dp).scale(0.7f + 0.3f * morph.value)) {
        Sym(R.drawable.sym_check, tint = cs.onPrimary, size = 80.dp)
    }
    Spacer(Modifier.height(32.dp))
    Text(stringResource(R.string.pair_done_title), style = MaterialTheme.typography.displaySmallEmphasized, color = cs.onSurface, modifier = Modifier.semantics { heading() })
    Spacer(Modifier.height(12.dp))
    Text(stringResource(R.string.pair_done_body, name), style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant, textAlign = TextAlign.Center)
}

@Composable
private fun Failed(f: PairPhase.Failed, controller: PairingController) {
    val n = f.offer.name
    val haptics = rememberHaptics()
    LaunchedEffect(f) { haptics.play(HapticPlan.Feel.REJECT) }
    val (title, body) = when (f.failure) {
        PairFailure.DENIED -> R.string.fail_denied_title to stringResource(R.string.fail_denied, n)
        PairFailure.EXPIRED -> R.string.fail_expired_title to stringResource(R.string.fail_expired, n)
        PairFailure.TIMED_OUT -> R.string.fail_timeout_title to stringResource(R.string.fail_timeout, n)
        PairFailure.MISMATCH -> R.string.fail_mismatch_title to stringResource(R.string.fail_mismatch, f.ours ?: "----", f.theirs ?: "----")
        PairFailure.BUSY -> R.string.fail_busy_title to stringResource(R.string.fail_busy, n)
        PairFailure.RATE_LIMITED -> R.string.fail_rate_title to stringResource(R.string.fail_rate)
        PairFailure.UNREACHABLE -> R.string.fail_unreachable_title to stringResource(R.string.fail_unreachable, n)
        PairFailure.STORE_FAILED -> R.string.fail_store_title to stringResource(R.string.fail_store)
        PairFailure.OUTDATED -> R.string.fail_outdated_title to stringResource(R.string.fail_outdated, n)
        PairFailure.FAILED -> R.string.fail_failed_title to stringResource(R.string.fail_failed)
    }
    Poster(Silhouette.PIXEL_TRIANGLE, R.drawable.sym_error, title, body, alarm = true) {
        if (f.failure.retryNow) {
            Button(onClick = { controller.send(PairEvent.Retry) }, modifier = Modifier.fillMaxWidth().height(ButtonDefaults.MediumContainerHeight)) {
                Sym(R.drawable.sym_restart_alt, size = 20.dp)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.pair_retry))
            }
            Spacer(Modifier.height(8.dp))
        }
        TextButton(onClick = { controller.send(PairEvent.Back) }) { Text(stringResource(R.string.pair_back)) }
    }
}

/** Pair by QR code (the laptop's Pair phone shortcut) or by address, for routers that hide devices. */
@Composable
private fun Fallbacks(controller: PairingController) {
    val cs = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    var address by remember { mutableStateOf("") }
    var looking by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<Int?>(null) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = cs.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.Top) {
                ShapeBadge(Silhouette.SQUARE, cs.secondaryContainer, Modifier.size(40.dp)) { Sym(R.drawable.sym_qr_code_scanner, tint = cs.onSecondaryContainer, size = 20.dp) }
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(stringResource(R.string.pair_by_qr), style = MaterialTheme.typography.titleMediumEmphasized, color = cs.onSurface)
                    Text(stringResource(R.string.pair_qr_steps), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                }
            }
        }
        Surface(shape = MaterialTheme.shapes.extraLarge, color = cs.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Row(Modifier.selectable(open, role = Role.Button) { open = !open }, verticalAlignment = Alignment.CenterVertically) {
                    ShapeBadge(Silhouette.COOKIE_6, cs.secondaryContainer, Modifier.size(40.dp)) { Sym(R.drawable.sym_router, tint = cs.onSecondaryContainer, size = 20.dp) }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.pair_by_address), style = MaterialTheme.typography.titleMediumEmphasized, color = cs.onSurface)
                        Text(stringResource(R.string.pair_address_explain), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                    }
                    Sym(R.drawable.sym_expand_more, tint = cs.onSurfaceVariant, modifier = Modifier.graphicsLayer { rotationZ = if (open) 180f else 0f })
                }
                AnimatedVisibility(open) {
                    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = address, onValueChange = { address = it.trim(); note = null },
                            modifier = Modifier.fillMaxWidth(), singleLine = true,
                            placeholder = { Text(stringResource(R.string.pair_address_hint), fontFamily = Code) },
                            textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = Code),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                            shape = MaterialTheme.shapes.large,
                        )
                        FilledTonalButton(onClick = {
                            looking = true
                            note = null
                            controller.probe(address, AddressProbe.DEFAULT_PORT) { r ->
                                looking = false
                                note = when (r) {
                                    is ProbeResult.Found -> null
                                    ProbeResult.BadAddress -> R.string.probe_bad
                                    ProbeResult.NoAnswer -> R.string.probe_none
                                    ProbeResult.NotAgent -> R.string.probe_not_agent
                                    ProbeResult.Mismatch -> R.string.probe_mismatch
                                }
                            }
                        }, enabled = !looking && address.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                            if (looking) LoadingIndicator(Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(if (looking) R.string.pair_address_looking else R.string.pair_address_go))
                        }
                        note?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = cs.error) }
                    }
                }
            }
        }
    }
}

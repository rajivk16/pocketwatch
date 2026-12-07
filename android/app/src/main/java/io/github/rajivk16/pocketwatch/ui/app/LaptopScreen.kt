package io.github.rajivk16.pocketwatch.ui.app

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.rajivk16.pocketwatch.R
import io.github.rajivk16.pocketwatch.model.Device
import io.github.rajivk16.pocketwatch.model.Hello
import io.github.rajivk16.pocketwatch.net.Agent
import io.github.rajivk16.pocketwatch.net.Reply
import io.github.rajivk16.pocketwatch.service.LiveService
import io.github.rajivk16.pocketwatch.theme.Silhouette
import io.github.rajivk16.pocketwatch.ui.Copy
import io.github.rajivk16.pocketwatch.ui.parts.Fact
import io.github.rajivk16.pocketwatch.ui.parts.Panel
import io.github.rajivk16.pocketwatch.ui.parts.SectionTitle
import io.github.rajivk16.pocketwatch.ui.parts.Segment
import io.github.rajivk16.pocketwatch.ui.parts.ShapeBadge
import io.github.rajivk16.pocketwatch.ui.parts.Sym
import io.github.rajivk16.pocketwatch.ui.state.Advice
import io.github.rajivk16.pocketwatch.ui.state.Check
import io.github.rajivk16.pocketwatch.ui.state.DiagLine
import io.github.rajivk16.pocketwatch.ui.state.FindNote
import io.github.rajivk16.pocketwatch.ui.state.Health
import io.github.rajivk16.pocketwatch.ui.state.LaptopModels
import io.github.rajivk16.pocketwatch.ui.state.PollNote
import io.github.rajivk16.pocketwatch.ui.state.RouteNote
import io.github.rajivk16.pocketwatch.ui.state.SensorCheck
import io.github.rajivk16.pocketwatch.ui.state.SensorHints
import io.github.rajivk16.pocketwatch.ui.state.SensorReports
import io.github.rajivk16.pocketwatch.ui.state.SensorState
import io.github.rajivk16.pocketwatch.ui.theme.Code

/**
 * Laptop: who the phone is paired with (name, its certificate fingerprint), find again and pair again,
 * the connection check with its one piece of advice, the remote address, the alerts and haptics switches, the
 * sensors report, and the phones the laptop trusts (each can be forgotten, this one too).
 */
@Composable
fun LaptopScreen(host: AppHost, tick: Tick) {
    val ctx = LocalContext.current
    val res = LocalResources.current
    val graph = host.graph
    val laptop = tick.view.laptop ?: return
    var hello by remember { mutableStateOf<Hello?>(null) }
    var devices by remember { mutableStateOf<Reply<List<Device>>?>(null) }
    var load by remember { mutableIntStateOf(0) }
    var deviceNote by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(load) {
        Thread({
            val h = graph.hello()
            val reply = graph.agent.devices()
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                hello = h ?: hello
                devices = reply
            }
        }, LOAD_THREAD).start()
    }
    val link = graph.connectionLog.snapshot()
    val diag = LaptopModels.diagnostics(tick.view, host.onWifi, link, tick.nowMs)
    LazyColumn(Modifier.fillMaxWidth(), contentPadding = ScreenPadding, verticalArrangement = Gap) {
        item(key = "identity") { Identity(laptop.name, laptop.shortFingerprint(), hello, tick.view.stats?.os, "${laptop.host}:${laptop.port}") }
        item(key = "buttons") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val searching = link.refinding
                FilledTonalButton(onClick = {
                    graph.refind { }
                    LiveService.start(ctx)
                }, enabled = !searching, modifier = Modifier.fillMaxWidth().height(ButtonDefaults.MediumContainerHeight)) {
                    if (searching) LoadingIndicator(Modifier.size(24.dp)) else Sym(R.drawable.sym_travel_explore, size = 20.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(if (searching) R.string.btn_finding else R.string.btn_find_again), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(onClick = { host.openPairing() }, modifier = Modifier.fillMaxWidth().height(ButtonDefaults.MediumContainerHeight)) {
                    Sym(R.drawable.sym_link, size = 20.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.btn_pair_again), maxLines = 1)
                }
            }
        }
        item(key = "diag") { Diagnostics(diag.lines, diag.advice, tick) }
        item(key = "remote") { Remote(host, laptop.alternate.orEmpty()) }
        item(key = "alerts") { AlertsPanel(graph.settings, tick.nowMs) }
        SensorReports.of(tick.view.stats)?.let { report -> item(key = "sensors") { SensorsReport(report, tick.view.stats?.os) } }
        item(key = "devices") {
            Devices(devices, tick.nowMs, deviceNote, onForget = { d ->
                host.confirm(
                    Confirm(res.getString(R.string.dialog_kicker), res.getString(R.string.dialog_forget_title, d.name), res.getString(R.string.dialog_forget_body), res.getString(R.string.dialog_forget_yes)) {
                        Thread({
                            val r = graph.agent.forget(d.id)
                            android.os.Handler(android.os.Looper.getMainLooper()).post {
                                deviceNote = if (r !is Reply.Ok) R.string.devices_forget_failed else null
                                load++
                            }
                        }, FORGET_THREAD).start()
                    },
                )
            }, onForgetSelf = {
                host.confirm(
                    Confirm(res.getString(R.string.dialog_kicker), res.getString(R.string.dialog_self_title), res.getString(R.string.dialog_self_body), res.getString(R.string.dialog_self_yes)) {
                        // Tell the laptop first (best effort), then forget here whatever it answered.
                        Thread({
                            graph.agent.forget(Agent.FORGET_SELF)
                            android.os.Handler(android.os.Looper.getMainLooper()).post {
                                graph.pairingStore.forget()
                                graph.widgets.request(urgent = true)
                                host.unpaired()
                            }
                        }, FORGET_THREAD).start()
                    },
                )
            })
        }
        item(key = "about") { AboutPanel() }
    }
}

private const val LOAD_THREAD = "laptop-load"
private const val FORGET_THREAD = "laptop-forget"
private const val REMOTE_THREAD = "laptop-remote"

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Identity(name: String, short: String, hello: Hello?, os: String?, address: String) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = MaterialTheme.shapes.extraExtraLarge, color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ShapeBadge(Silhouette.COOKIE_12, cs.primaryContainer, Modifier.size(64.dp)) { Sym(R.drawable.sym_laptop_windows, tint = cs.onPrimaryContainer, size = 30.dp) }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.laptop_kicker), style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
                    Text(name, style = MaterialTheme.typography.headlineSmall, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Surface(shape = CircleShape, color = cs.surfaceContainerHighest) {
                Text(stringResource(R.string.laptop_fp, short), fontFamily = Code, style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
            }
            Text(stringResource(R.string.laptop_identity), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Fact(stringResource(R.string.fact_address), address)
                hello?.let {
                    Fact(stringResource(R.string.fact_protocol), stringResource(R.string.fact_protocol_value, it.version))
                    Fact(stringResource(R.string.fact_phones), it.paired.toString())
                }
                os?.let { Fact(stringResource(R.string.fact_os), it) }
            }
        }
    }
}

@Composable
private fun Diagnostics(lines: List<DiagLine>, advice: Advice?, tick: Tick) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val trouble = lines.any { it.health == Health.BAD || it.health == Health.WARN }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        SectionTitle(stringResource(R.string.diag_title)) {
            Surface(shape = CircleShape, color = if (trouble) cs.errorContainer else cs.primaryContainer) {
                Text(stringResource(if (trouble) R.string.diag_trouble else R.string.diag_all_good), style = MaterialTheme.typography.labelLargeEmphasized, color = if (trouble) cs.onErrorContainer else cs.onPrimaryContainer, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
            }
        }
        advice?.let { a ->
            Surface(shape = MaterialTheme.shapes.extraLarge, color = cs.tertiaryContainer, modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    ShapeBadge(Silhouette.CIRCLE, cs.tertiary, Modifier.size(36.dp)) { Sym(R.drawable.sym_info, tint = cs.onTertiary, size = 18.dp) }
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(adviceText(a)), style = MaterialTheme.typography.bodyMedium, color = cs.onTertiaryContainer)
                }
            }
        }
        lines.forEachIndexed { i, l ->
            val (icon, label) = checkLabel(l.check)
            val value = diagValue(l, ctx, tick)
            val tint = when (l.health) {
                Health.GOOD -> cs.primary
                Health.WARN -> cs.tertiary
                Health.BAD -> cs.error
                Health.NEUTRAL -> cs.onSurfaceVariant
            }
            Segment(i, lines.size) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Sym(icon, tint = tint, size = 20.dp)
                    Spacer(Modifier.width(14.dp))
                    Text(stringResource(label), style = MaterialTheme.typography.bodyLarge, color = cs.onSurface, modifier = Modifier.weight(1f))
                    Text(value, style = MaterialTheme.typography.labelLargeEmphasized, color = if (l.health == Health.NEUTRAL) cs.onSurfaceVariant else tint, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 12.dp))
                }
            }
        }
    }
}

private fun checkLabel(c: Check): Pair<Int, Int> = when (c) {
    Check.WIFI -> R.drawable.sym_wifi to R.string.diag_wifi
    Check.ADDRESS -> R.drawable.sym_router to R.string.diag_address
    Check.REMOTE_ADDRESS -> R.drawable.sym_vpn_lock to R.string.diag_remote
    Check.ROUTE -> R.drawable.sym_public to R.string.diag_route
    Check.LAST_ANSWER -> R.drawable.sym_check_circle to R.string.diag_answer
    Check.LATENCY -> R.drawable.sym_speed to R.string.diag_latency
    Check.LAST_POLL -> R.drawable.sym_sync to R.string.diag_poll
    Check.DISCOVERY -> R.drawable.sym_radar to R.string.diag_find
}

private fun diagValue(l: DiagLine, ctx: android.content.Context, tick: Tick): String = when (l.check) {
    Check.WIFI -> ctx.getString(if (l.health == Health.GOOD) R.string.diag_wifi_on else R.string.diag_wifi_off)
    Check.REMOTE_ADDRESS -> l.value ?: ctx.getString(R.string.diag_remote_none)
    Check.ROUTE -> when (l.route) {
        RouteNote.LAN -> ctx.getString(R.string.diag_route_lan, l.value.orEmpty())
        RouteNote.TAILSCALE -> ctx.getString(R.string.diag_route_tailscale, l.value.orEmpty())
        RouteNote.REMOTE -> ctx.getString(R.string.diag_route_remote, l.value.orEmpty())
        RouteNote.NONE -> l.value.orEmpty()
    }
    Check.LAST_ANSWER -> l.ageMs?.let { Copy.ago(ctx, it) } ?: ctx.getString(R.string.fact_never)
    Check.LAST_POLL -> {
        val what = ctx.getString(
            when (l.poll) {
                PollNote.NONE -> R.string.diag_poll_none
                PollNote.OK -> R.string.diag_poll_ok
                PollNote.NO_ANSWER -> R.string.diag_poll_no_answer
                PollNote.REFUSED -> R.string.diag_poll_refused
                PollNote.LOCKED -> R.string.diag_poll_locked
                PollNote.OTHER_CERT -> R.string.diag_poll_cert
            },
        )
        l.ageMs?.let { ctx.getString(R.string.diag_poll_when, what, Copy.ago(ctx, it)) } ?: what
    }
    Check.DISCOVERY -> when (l.find) {
        FindNote.NEVER -> ctx.getString(R.string.diag_find_never)
        FindNote.SEARCHING -> ctx.getString(R.string.diag_find_searching)
        FindNote.FOUND -> ctx.getString(R.string.diag_find_found, l.value.orEmpty())
        FindNote.MISSED -> ctx.getString(R.string.diag_find_missed)
    }
    else -> l.value.orEmpty()
}

private fun adviceText(a: Advice): Int = when (a) {
    Advice.JOIN_WIFI -> R.string.advice_wifi
    Advice.CHECK_TAILSCALE -> R.string.advice_tailscale
    Advice.WAKE_LAPTOP -> R.string.advice_wake
    Advice.REPAIR -> R.string.advice_repair
    Advice.WAIT -> R.string.advice_wait
    Advice.PATIENCE -> R.string.advice_patience
}

/** The remote (Tailscale) address: type it, save it, and the app checks whether the laptop answers there. */
@Composable
private fun Remote(host: AppHost, stored: String) {
    val graph = host.graph
    val ctx = LocalContext.current
    var text by remember(stored) { mutableStateOf(stored) }
    var note by remember { mutableStateOf<Int?>(null) }
    var bad by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    Panel {
        SectionTitle(stringResource(R.string.remote_title))
        Text(stringResource(R.string.remote_explain), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(
            value = text,
            onValueChange = { text = it.trim(); bad = false },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            isError = bad,
            label = { Text(stringResource(R.string.remote_title)) },
            placeholder = { Text(stringResource(R.string.remote_hint), fontFamily = Code) },
            leadingIcon = { Sym(R.drawable.sym_vpn_lock, size = 20.dp) },
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = Code),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
            shape = MaterialTheme.shapes.large,
        )
        Button(onClick = {
            if (!graph.pairingStore.setAlternate(text)) {
                bad = true
                note = R.string.remote_bad
                return@Button
            }
            LiveService.start(ctx) // the poll loop picks the address up at once
            if (text.isBlank()) {
                note = R.string.remote_cleared
                return@Button
            }
            note = R.string.remote_saved
            checking = true
            Thread({
                val ok = graph.remoteAnswers()
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    checking = false
                    note = if (ok) R.string.remote_answered else R.string.remote_silent
                }
            }, REMOTE_THREAD).start()
        }, enabled = !checking, modifier = Modifier.fillMaxWidth()) {
            if (checking) LoadingIndicator(Modifier.size(20.dp)) else Sym(R.drawable.sym_check, size = 18.dp)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.remote_save))
        }
        note?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun SensorsReport(report: io.github.rajivk16.pocketwatch.ui.state.SensorReport, os: String?) {
    val cs = MaterialTheme.colorScheme
    val present = report.lines.count { it.present }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        SectionTitle(stringResource(R.string.sensors_title)) {
            Text(
                if (present == report.lines.size) stringResource(R.string.sensors_all) else stringResource(R.string.sensors_some, present, report.lines.size),
                style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant,
            )
        }
        report.lines.forEachIndexed { i, l ->
            Segment(i, report.lines.size) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Sym(sensorIcon(l.check), tint = if (l.present) cs.primary else cs.outline, size = 20.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(sensorLabel(l.check)), style = MaterialTheme.typography.bodyLarge, color = cs.onSurface)
                        // Present readings say where they come from ("82°C · from HWiNFO"); missing ones say why.
                        val state = when {
                            l.state == SensorState.AGENT && l.value == null -> stringResource(R.string.ss_agent_bare)
                            l.present -> stringResource(sensorState(l.state), l.value.orEmpty())
                            else -> stringResource(sensorState(l.state))
                        }
                        Text(state, style = MaterialTheme.typography.bodySmall, color = if (l.present) cs.onSurfaceVariant else cs.tertiary)
                    }
                    if (l.present) Sym(R.drawable.sym_check_circle, tint = cs.primary, size = 20.dp)
                }
            }
        }
        report.hint?.let { h ->
            SensorHints.of(h, os)?.let {
                Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp))
            }
        }
    }
}

@DrawableRes
private fun sensorIcon(c: SensorCheck): Int = when (c) {
    SensorCheck.CPU_TEMP -> R.drawable.sym_thermostat
    SensorCheck.GPU -> R.drawable.sym_developer_board
    SensorCheck.BATTERY -> R.drawable.sym_battery_5_bar
    SensorCheck.WIFI -> R.drawable.sym_wifi
    SensorCheck.DRIVES -> R.drawable.sym_hard_drive
    SensorCheck.DISK_TEMP -> R.drawable.sym_local_fire_department
    SensorCheck.FANS -> R.drawable.sym_mode_fan
}

private fun sensorLabel(c: SensorCheck): Int = when (c) {
    SensorCheck.CPU_TEMP -> R.string.sc_cpu_temp
    SensorCheck.GPU -> R.string.sc_gpu
    SensorCheck.BATTERY -> R.string.sc_battery
    SensorCheck.WIFI -> R.string.sc_wifi
    SensorCheck.DRIVES -> R.string.sc_drives
    SensorCheck.DISK_TEMP -> R.string.sc_disk_temp
    SensorCheck.FANS -> R.string.sc_fans
}

private fun sensorState(s: SensorState): Int = when (s) {
    SensorState.AGENT -> R.string.ss_agent
    SensorState.HWINFO -> R.string.ss_hwinfo
    SensorState.HELPER -> R.string.ss_helper
    SensorState.NOT_REPORTED -> R.string.ss_not_reported
    SensorState.NEEDS_HELPER -> R.string.ss_needs_helper
    SensorState.HWINFO_STOPPED -> R.string.ss_hwinfo_stopped
    SensorState.HELPER_STALE -> R.string.ss_helper_stale
    SensorState.OLD_AGENT -> R.string.ss_old_agent
}


@Composable
private fun Devices(reply: Reply<List<Device>>?, nowMs: Long, note: Int?, onForget: (io.github.rajivk16.pocketwatch.ui.state.DeviceRow) -> Unit, onForgetSelf: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        SectionTitle(stringResource(R.string.devices_title))
        when (reply) {
            null -> Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                LoadingIndicator(Modifier.size(32.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.devices_loading), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            }
            is Reply.Ok -> {
                val rows = LaptopModels.devices(reply.value, nowMs)
                Text(pluralStringResource(R.plurals.devices_count, rows.size, rows.size), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
                rows.forEachIndexed { i, d ->
                    Segment(i, rows.size, color = if (d.thisPhone) cs.secondaryContainer else cs.surfaceContainer) {
                        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Sym(R.drawable.sym_smartphone, tint = if (d.thisPhone) cs.onSecondaryContainer else cs.onSurfaceVariant, size = 22.dp)
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(d.name.ifBlank { stringResource(R.string.device_unnamed) }, style = MaterialTheme.typography.bodyLarge, color = if (d.thisPhone) cs.onSecondaryContainer else cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val sub = if (d.thisPhone) stringResource(R.string.device_this) else d.lastSeen?.let { stringResource(R.string.device_seen, it) }
                                sub?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (d.thisPhone) cs.onSecondaryContainer else cs.onSurfaceVariant) }
                            }
                            if (!d.thisPhone) {
                                val spoken = stringResource(R.string.a11y_forget_device, d.name)
                                TextButton(onClick = { onForget(d) }, modifier = Modifier.semantics { contentDescription = spoken }) {
                                    Text(stringResource(R.string.device_forget), color = cs.error)
                                }
                            }
                        }
                    }
                }
            }
            else -> Text(stringResource(R.string.devices_unreachable), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(4.dp))
        }
        note?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = cs.error, modifier = Modifier.padding(4.dp)) }
        Spacer(Modifier.height(12.dp))
        Panel {
            Text(stringResource(R.string.forget_title), style = MaterialTheme.typography.titleMediumEmphasized, color = cs.onSurface)
            Text(stringResource(R.string.forget_self_explain), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            OutlinedButton(onClick = onForgetSelf, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.outlinedButtonColors(contentColor = cs.error)) {
                Sym(R.drawable.sym_delete, size = 18.dp)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.btn_forget_self))
            }
        }
    }
}

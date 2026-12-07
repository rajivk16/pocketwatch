package io.github.rajivk16.pocketwatch.ui.app

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.rajivk16.pocketwatch.R
import io.github.rajivk16.pocketwatch.core.HapticPlan.Feel
import io.github.rajivk16.pocketwatch.data.AlertKind
import io.github.rajivk16.pocketwatch.data.AppSettings
import io.github.rajivk16.pocketwatch.ui.parts.Panel
import io.github.rajivk16.pocketwatch.ui.parts.SectionTitle
import io.github.rajivk16.pocketwatch.ui.parts.rememberHaptics

/**
 * Laptop tab: one switch per alert kind and the app's haptics switch. Turning an alert on is the moment the
 * notification permission is asked for (Android 13+), never before; when the system blocks notifications the
 * switches read off and a line says why, with the way to fix it.
 */
@Composable
fun AlertsPanel(settings: AppSettings, nowMs: Long) {
    val ctx = LocalContext.current
    val haptics = rememberHaptics()
    var version by remember { mutableIntStateOf(0) }
    val allowed = remember(nowMs / RECHECK_MS, version) { notificationsAllowed(ctx) }
    // Android asks once (twice at most); after that only Settings can grant it, so the line says so.
    val canAsk = remember(version) { needsPermission(ctx) && !settings.notificationsAsked }
    val on = remember(version) { AlertKind.entries.associateWith(settings::alert) }
    val hapticsOn = remember(version) { settings.haptics }
    var asking by remember { mutableStateOf<AlertKind?>(null) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        asking?.let { if (granted) settings.setAlert(it, true) }
        asking = null
        version++
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle(stringResource(R.string.sec_alerts))
        Panel {
            Text(stringResource(R.string.alerts_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            when {
                allowed -> Unit
                // Never asked yet: no alarm, just what will happen.
                canAsk -> Text(stringResource(R.string.alerts_will_ask), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                else -> {
                    Text(stringResource(R.string.alerts_blocked), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
                    TextButton(onClick = { openNotificationSettings(ctx) }, contentPadding = ButtonDefaults.TextButtonWithIconContentPadding) {
                        Text(stringResource(R.string.alerts_open_settings))
                    }
                }
            }
            AlertKind.entries.forEach { kind ->
                HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
                val (title, sub) = copy(kind)
                SwitchRow(title, sub, checked = allowed && on.getValue(kind)) { want ->
                    when {
                        !want -> settings.setAlert(kind, false)
                        allowed -> settings.setAlert(kind, true)
                        canAsk && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
                            asking = kind
                            settings.notificationsAsked = true
                            ask.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                        else -> openNotificationSettings(ctx)
                    }
                    version++
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
            SwitchRow(R.string.sw_haptics, R.string.sw_haptics_sub, checked = hapticsOn) { want ->
                settings.haptics = want
                version++
                if (want) haptics.play(Feel.CONFIRM) // the switch shows what it turned on
            }
        }
    }
}

@Composable
private fun SwitchRow(@StringRes title: Int, @StringRes sub: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(title), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(sub), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(16.dp))
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** The switch's title and its one-line explanation. */
private fun copy(kind: AlertKind): Pair<Int, Int> = when (kind) {
    AlertKind.CLAUDE_FINISHED -> R.string.alert_sw_claude to R.string.alert_sw_claude_sub
    AlertKind.RUNNING_HOT -> R.string.alert_sw_hot to R.string.alert_sw_hot_sub
    AlertKind.BATTERY_LOW -> R.string.alert_sw_battery to R.string.alert_sw_battery_sub
    AlertKind.OFFLINE -> R.string.alert_sw_offline to R.string.alert_sw_offline_sub
}

private fun notificationsAllowed(ctx: Context): Boolean =
    ctx.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

/** Android 13+ and not granted (whether the dialog can still appear is [AppSettings.notificationsAsked]'s call). */
private fun needsPermission(ctx: Context): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

private fun openNotificationSettings(ctx: Context) {
    val i = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { ctx.startActivity(i) }
}

private const val RECHECK_MS = 2_000L

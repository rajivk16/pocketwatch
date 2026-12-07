package io.github.rajivk16.pocketwatch.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import io.github.rajivk16.pocketwatch.MainActivity
import io.github.rajivk16.pocketwatch.R
import io.github.rajivk16.pocketwatch.data.AlertKind
import io.github.rajivk16.pocketwatch.data.AppSettings
import io.github.rajivk16.pocketwatch.ui.state.AlertTracker
import io.github.rajivk16.pocketwatch.ui.state.AlertTracker.Event

/**
 * Turns [AlertTracker] events into notifications, for the kinds the owner left on (Laptop tab). Three channels,
 * so each can also be tuned or silenced in the system settings: Claude Code, Laptop health, Connection. One
 * notification per kind: a new episode replaces the last one instead of piling up.
 */
class Alerts(private val ctx: Context, private val settings: AppSettings) {
    private val nm = ctx.getSystemService(NotificationManager::class.java)

    /** Creates the channels (idempotent; the system keeps the owner's changes to them). */
    fun channels() {
        nm.createNotificationChannels(
            listOf(
                NotificationChannel(CH_CLAUDE, ctx.getString(R.string.ch_claude), NotificationManager.IMPORTANCE_DEFAULT),
                NotificationChannel(CH_HEALTH, ctx.getString(R.string.ch_health), NotificationManager.IMPORTANCE_DEFAULT),
                NotificationChannel(CH_CONNECTION, ctx.getString(R.string.ch_connection), NotificationManager.IMPORTANCE_DEFAULT),
            ),
        )
    }

    /** False when the system blocks this app's notifications (permission denied, or switched off). */
    fun allowed(): Boolean = nm.areNotificationsEnabled()

    fun post(e: Event) {
        val kind = AlertTracker.kindOf(e)
        if (!settings.alert(kind) || !allowed()) return
        channels()
        val res = ctx.resources
        val (title, text) = when (e) {
            is Event.Hot -> ctx.getString(R.string.alert_hot_title) to
                (e.cause?.let { ctx.getString(R.string.alert_hot_text_cause, e.tempC, it) } ?: ctx.getString(R.string.alert_hot_text, e.tempC))
            is Event.BatteryLow -> ctx.getString(R.string.alert_battery_title) to ctx.getString(R.string.alert_battery_text, e.percent)
            is Event.ClaudeFinished -> ctx.getString(R.string.alert_claude_title, e.project) to
                res.getQuantityString(R.plurals.alert_claude_text, e.minutes, e.minutes)
            is Event.Offline -> ctx.getString(R.string.alert_offline_title) to
                res.getQuantityString(R.plurals.alert_offline_text, e.minutes, e.minutes)
        }
        val tap = PendingIntent.getActivity(
            ctx, kind.ordinal + 1, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(ctx, channelOf(kind))
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(tap)
            .setAutoCancel(true)
            .setCategory(if (kind == AlertKind.CLAUDE_FINISHED) Notification.CATEGORY_STATUS else Notification.CATEGORY_ALARM)
            .build()
        nm.notify(ID_BASE + kind.ordinal, n)
    }

    companion object {
        const val CH_CLAUDE = "claude"
        const val CH_HEALTH = "health"
        const val CH_CONNECTION = "connection"
        private const val ID_BASE = 100

        fun channelOf(kind: AlertKind): String = when (kind) {
            AlertKind.CLAUDE_FINISHED -> CH_CLAUDE
            AlertKind.RUNNING_HOT, AlertKind.BATTERY_LOW -> CH_HEALTH
            AlertKind.OFFLINE -> CH_CONNECTION
        }
    }
}

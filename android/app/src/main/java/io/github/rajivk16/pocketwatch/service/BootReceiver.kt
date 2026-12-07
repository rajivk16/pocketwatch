package io.github.rajivk16.pocketwatch.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.rajivk16.pocketwatch.widget.WidgetCatalog

/** Restarts polling after a reboot or an app update. Not exported: only the system delivers these. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED ->
                if (WidgetCatalog.hasWidgets(ctx)) LiveService.start(ctx)
        }
    }
}

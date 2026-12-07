package io.github.rajivk16.pocketwatch.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import io.github.rajivk16.pocketwatch.ActionsWidget
import io.github.rajivk16.pocketwatch.ClaudeSessionsWidget
import io.github.rajivk16.pocketwatch.ClaudeWidget
import io.github.rajivk16.pocketwatch.NetworkWidget
import io.github.rajivk16.pocketwatch.PowerWidget
import io.github.rajivk16.pocketwatch.PrintWidget
import io.github.rajivk16.pocketwatch.PulseWidget
import io.github.rajivk16.pocketwatch.R
import io.github.rajivk16.pocketwatch.VitalsWidget
import io.github.rajivk16.pocketwatch.VitalsXlWidget
import io.github.rajivk16.pocketwatch.widget.layout.Kind

/** One widget as the app offers it: its kind, provider, and how the gallery and Print setup name it. */
data class CatalogEntry(val kind: Kind, val provider: Class<out PrintWidget>, val title: Int, val blurb: Int)

/**
 * Every widget the app ships, in gallery order. The single map between pure [Kind]s and Android providers; the
 * app's screens (Phase C) list widgets and render previews through it.
 */
object WidgetCatalog {
    /** All widgets. */
    val entries = listOf(
        CatalogEntry(Kind.VITALS, VitalsWidget::class.java, R.string.w_vitals_title, R.string.w_vitals_blurb),
        CatalogEntry(Kind.VITALS_XL, VitalsXlWidget::class.java, R.string.w_vitals_xl_title, R.string.w_vitals_xl_blurb),
        CatalogEntry(Kind.PULSE, PulseWidget::class.java, R.string.w_pulse_title, R.string.w_pulse_blurb),
        CatalogEntry(Kind.CLAUDE, ClaudeWidget::class.java, R.string.w_claude_title, R.string.w_claude_blurb),
        CatalogEntry(Kind.SESSIONS, ClaudeSessionsWidget::class.java, R.string.w_sessions_title, R.string.w_sessions_blurb),
        CatalogEntry(Kind.NETWORK, NetworkWidget::class.java, R.string.w_network_title, R.string.w_network_blurb),
        CatalogEntry(Kind.POWER, PowerWidget::class.java, R.string.w_power_title, R.string.w_power_blurb),
        CatalogEntry(Kind.ACTIONS, ActionsWidget::class.java, R.string.w_actions_title, R.string.w_actions_blurb),
    )

    /** The entry of [kind]. */
    fun of(kind: Kind): CatalogEntry = entries.first { it.kind == kind }

    /** The entry whose provider is [className], if any. */
    fun forProvider(className: String?): CatalogEntry? = entries.firstOrNull { it.provider.name == className }

    /** The component of [entry]'s provider. */
    fun component(ctx: Context, entry: CatalogEntry) = ComponentName(ctx, entry.provider)

    /** The placed widget ids of [entry]. */
    fun ids(ctx: Context, mgr: AppWidgetManager, entry: CatalogEntry): IntArray = mgr.getAppWidgetIds(component(ctx, entry))

    /** True when any widget of this app is on a home screen. */
    fun hasWidgets(ctx: Context): Boolean {
        val mgr = AppWidgetManager.getInstance(ctx)
        return entries.any { ids(ctx, mgr, it).isNotEmpty() }
    }

    /** Asks the launcher to place [entry] (the person confirms in a system dialog); false if it cannot. */
    fun pin(ctx: Context, entry: CatalogEntry): Boolean {
        val mgr = AppWidgetManager.getInstance(ctx)
        return mgr.isRequestPinAppWidgetSupported && mgr.requestPinAppWidget(component(ctx, entry), null, null)
    }
}

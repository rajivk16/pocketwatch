package io.github.rajivk16.pocketwatch.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import io.github.rajivk16.pocketwatch.ActionReceiver
import io.github.rajivk16.pocketwatch.MainActivity
import io.github.rajivk16.pocketwatch.R
import io.github.rajivk16.pocketwatch.widget.kit.DisplayList
import io.github.rajivk16.pocketwatch.widget.layout.Frame
import io.github.rajivk16.pocketwatch.widget.layout.Sizing
import kotlin.math.roundToInt

/** Builds the RemoteViews of one printed widget and reads the size the launcher gave it. */
object WidgetViews {
    private val TARGETS = intArrayOf(R.id.t0, R.id.t1, R.id.t2)
    private val CELLS = intArrayOf(R.id.c0, R.id.c1, R.id.c2)
    private const val TAP_REQUEST_BASE = 100
    private const val DEFAULT_W = 250
    private const val DEFAULT_H = 110

    /** The frame to print widget [id] at, from its option bundle and the current orientation. */
    fun frame(ctx: Context, mgr: AppWidgetManager, id: Int): Frame {
        val o = mgr.getAppWidgetOptions(id)
        val portrait = ctx.resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE
        return Sizing.pick(
            sizes(o),
            o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, DEFAULT_W).toFloat(),
            o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, DEFAULT_H).toFloat(),
            o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, DEFAULT_W).toFloat(),
            o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, DEFAULT_H).toFloat(),
            portrait,
        )
    }

    private fun sizes(o: Bundle): List<Frame> {
        val list: List<SizeF>? = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                o.getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java)
            // API 31 and 32 only have the untyped getter.
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                @Suppress("DEPRECATION") o.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
            else -> null
        }
        return list.orEmpty().map { Frame(it.width, it.height) }
    }

    /**
     * The widget's views: [art] full-bleed, described as [dl] says, tapping through to the app; each of the
     * display list's targets becomes a tap area exactly over its button, sending an [ActionReceiver] tap.
     */
    fun build(ctx: Context, dl: DisplayList, art: Bitmap): RemoteViews {
        val v = RemoteViews(ctx.packageName, R.layout.widget_print)
        v.setImageViewBitmap(R.id.art, art)
        v.setContentDescription(R.id.root, dl.description)
        v.setOnClickPendingIntent(R.id.root, openApp(ctx))
        val px = art.width / dl.w
        TARGETS.forEachIndexed { i, target ->
            val t = dl.targets.firstOrNull { it.index == i }
            v.setViewVisibility(target, if (t == null) View.GONE else View.VISIBLE)
            if (t == null) return@forEachIndexed
            // The cell fills its wrapper's padded area, which is the target's box in pixels.
            v.setViewPadding(
                target,
                (t.box.l * px).roundToInt(), (t.box.t * px).roundToInt(),
                ((dl.w - t.box.r) * px).roundToInt(), ((dl.h - t.box.b) * px).roundToInt(),
            )
            v.setContentDescription(CELLS[i], t.description)
            v.setOnClickPendingIntent(CELLS[i], tap(ctx, i))
        }
        return v
    }

    /** The picker preview views (Android 15+): just the printed sample. */
    fun preview(ctx: Context, art: Bitmap): RemoteViews =
        RemoteViews(ctx.packageName, R.layout.widget_preview).apply { setImageViewBitmap(R.id.art, art) }

    private fun openApp(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 0, Intent(ctx, MainActivity::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun tap(ctx: Context, index: Int): PendingIntent = PendingIntent.getBroadcast(
        ctx, TAP_REQUEST_BASE + index,
        Intent(ctx, ActionReceiver::class.java).setAction(ActionReceiver.ACTION_TAP).putExtra(ActionReceiver.EXTRA_INDEX, index),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

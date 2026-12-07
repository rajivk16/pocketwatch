package io.github.rajivk16.pocketwatch.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import io.github.rajivk16.pocketwatch.theme.Themes
import io.github.rajivk16.pocketwatch.widget.layout.SampleState
import io.github.rajivk16.pocketwatch.widget.layout.Samples
import io.github.rajivk16.pocketwatch.widget.layout.Scene
import io.github.rajivk16.pocketwatch.widget.options.WidgetOptions

/**
 * Generated previews for the system widget picker (Android 15+): every provider gets a print of sample data in
 * the real look, so the picker shows the widget, not the app icon. Older systems use the static
 * `previewImage` drawables declared in each provider's XML.
 *
 * The system rate-limits [AppWidgetManager.setWidgetPreview], so previews are published once per app install
 * or update, [REVISION] (bump it when the look changes materially) and app theme (the picker shows the widgets
 * in the theme they will print in); a refused call is retried next start.
 */
object Previews {
    /** Bump when the widgets' look changes enough that the picker should show it. */
    private const val REVISION = 1
    private const val FILE = "widget_previews"
    private const val KEY = "published"

    /** Publishes the previews if this build has not yet. Blocking (renders bitmaps); call off the main thread. */
    fun publishIfNeeded(ctx: Context, renderer: WidgetRenderer, nowMs: Long) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
        val app = ctx.applicationContext
        val stamp = "$REVISION.${Themes.current}.${Themes.dark(app)}.${app.packageManager.getPackageInfo(app.packageName, PackageManager.PackageInfoFlags.of(0)).lastUpdateTime}"
        val sp = app.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        if (sp.getString(KEY, null) == stamp) return
        val mgr = AppWidgetManager.getInstance(app)
        val density = app.resources.displayMetrics.density
        val view = Samples.view(SampleState.LIVE, nowMs)
        val published = WidgetCatalog.entries.all { entry ->
            val scene = Scene(view, WidgetOptions())
            val dl = renderer.compose(entry.kind, scene, entry.kind.preview, nowMs)
            val art = renderer.bitmap(dl, density, renderer.lookOf(scene))
            val ok = mgr.setWidgetPreview(
                WidgetCatalog.component(app, entry), AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN, WidgetViews.preview(app, art),
            )
            art.recycle()
            ok
        }
        if (published) sp.edit().putString(KEY, stamp).apply()
    }
}

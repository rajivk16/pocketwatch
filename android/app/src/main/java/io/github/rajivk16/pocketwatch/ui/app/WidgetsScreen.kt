package io.github.rajivk16.pocketwatch.ui.app

import android.appwidget.AppWidgetManager
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.rajivk16.pocketwatch.R
import io.github.rajivk16.pocketwatch.theme.Appearance
import io.github.rajivk16.pocketwatch.theme.Contrast
import io.github.rajivk16.pocketwatch.theme.Role as ColorRole
import io.github.rajivk16.pocketwatch.theme.ThemeId
import io.github.rajivk16.pocketwatch.theme.Themes
import io.github.rajivk16.pocketwatch.ui.parts.SectionTitle
import io.github.rajivk16.pocketwatch.ui.parts.ShapeBadge
import io.github.rajivk16.pocketwatch.ui.parts.Sym
import io.github.rajivk16.pocketwatch.ui.state.GalleryItem
import io.github.rajivk16.pocketwatch.ui.state.GalleryModel
import io.github.rajivk16.pocketwatch.ui.state.OptionSheet
import io.github.rajivk16.pocketwatch.ui.state.Shelf
import io.github.rajivk16.pocketwatch.ui.state.Shelves
import io.github.rajivk16.pocketwatch.ui.theme.LocalLook
import io.github.rajivk16.pocketwatch.widget.CatalogEntry
import io.github.rajivk16.pocketwatch.widget.WidgetCatalog
import io.github.rajivk16.pocketwatch.widget.layout.Frame
import io.github.rajivk16.pocketwatch.widget.layout.Kind
import io.github.rajivk16.pocketwatch.widget.layout.Scene
import io.github.rajivk16.pocketwatch.widget.options.Accent
import io.github.rajivk16.pocketwatch.widget.options.Density
import io.github.rajivk16.pocketwatch.widget.options.Figure
import io.github.rajivk16.pocketwatch.widget.options.GaugeStyle
import io.github.rajivk16.pocketwatch.widget.options.OptionKey
import io.github.rajivk16.pocketwatch.widget.options.SparkWindow
import io.github.rajivk16.pocketwatch.widget.options.ThemeChoice
import io.github.rajivk16.pocketwatch.widget.options.WidgetOptions

/**
 * Widgets: the look (theme cards, appearance and contrast), then the eight widgets drawn live from the laptop
 * (or from samples until it answers), filtered by footprint, each with Pin and Customise.
 */
@Composable
fun WidgetsScreen(host: AppHost, tick: Tick) {
    val ctx = LocalContext.current
    val graph = host.graph
    val printer = remember { PreviewPrinter(graph.renderer) }
    DisposableEffect(printer) { onDispose { printer.close() } }
    var shelf by remember { mutableStateOf(Shelf.ALL) }
    var sheet by remember { mutableStateOf<CatalogEntry?>(null) }
    var saved by remember { mutableStateOf(0) }
    val mgr = remember { AppWidgetManager.getInstance(ctx) }
    // Placed counts are read again every few seconds (the person may add widgets from the home screen meanwhile).
    val bucket = tick.nowMs / COUNT_MS
    val gallery = remember(bucket, saved) {
        GalleryModel.of(
            WidgetCatalog.entries.map { it.kind },
            placed = { kind -> runCatching { WidgetCatalog.ids(ctx, mgr, WidgetCatalog.of(kind)).size }.getOrNull() },
            defaults = graph.optionStore::defaults,
        )
    }
    val source = GalleryModel.source(tick.view, tick.nowMs)
    LazyColumn(Modifier.fillMaxWidth(), contentPadding = ScreenPadding, verticalArrangement = Gap) {
        item(key = "look") { LookPanel() }
        item(key = "head") {
            Column(Modifier.padding(top = 12.dp)) {
                Text(stringResource(R.string.gallery_title), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.gallery_lede), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(if (source.live) R.string.gallery_live else R.string.gallery_sample) +
                        (gallery.placedTotal?.let { " · " + pluralStringResource(R.plurals.gallery_on_home, it, it) } ?: ""),
                    style = MaterialTheme.typography.labelLarge, color = if (source.live) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item(key = "shelves") { Shelves(shelf, Shelves.counts(WidgetCatalog.entries.map { it.kind })) { shelf = it } }
        val shown = gallery.items.filter { Shelves.shows(shelf, it.kind) }
        items(shown, key = { it.kind.name }) { item ->
            GalleryCard(item, Scene(source.view, item.options, graph.actionArm.armed()), tick.nowMs, source.live, printer, Modifier.animateItem(), onPin = {
                val ok = WidgetCatalog.pin(ctx, WidgetCatalog.of(item.kind))
                host.toast(if (ok) R.string.pin_sent else R.string.pin_unsupported)
            }, onCustomise = { sheet = WidgetCatalog.of(item.kind) })
        }
    }
    sheet?.let { entry ->
        CustomiseSheet(entry, graph.optionStore.defaults(entry.kind), source.view.let { Scene(it, WidgetOptions(), graph.actionArm.armed()) }, tick.nowMs, printer,
            onDismiss = { sheet = null },
            onSave = { o ->
                graph.optionStore.saveDefaults(entry.kind, o)
                saved++
                host.toast(R.string.sheet_saved)
                sheet = null
            },
            onPin = { o ->
                graph.optionStore.saveDefaults(entry.kind, o)
                saved++
                val ok = WidgetCatalog.pin(ctx, entry)
                host.toast(if (ok) R.string.pin_sent else R.string.pin_unsupported)
                sheet = null
            })
    }
}

private const val COUNT_MS = 3_000L

// ---------------------------------------------------------------- look

/** The theme cards, the appearance and the contrast. */
@Composable
private fun LookPanel() {
    val ctx = LocalContext.current
    val info = LocalLook.current
    val look = info.look
    Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 20.dp)) {
            Column(Modifier.padding(horizontal = 20.dp)) {
                SectionTitle(stringResource(R.string.look_title))
                Text(stringResource(R.string.theme_note), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(16.dp))
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(ThemeId.entries, key = { it.name }) { id ->
                    ThemeCard(id, selected = look.theme == id, dark = info.dark, contrast = look.contrast) { Themes.choose(ctx, look.copy(theme = id)) }
                }
            }
            Spacer(Modifier.height(20.dp))
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.look_appearance), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Connected(
                    Appearance.entries, look.appearance,
                    label = { stringResource(when (it) { Appearance.SYSTEM -> R.string.look_system; Appearance.LIGHT -> R.string.look_light; Appearance.DARK -> R.string.look_dark }) },
                    icon = { when (it) { Appearance.SYSTEM -> R.drawable.sym_brightness_auto; Appearance.LIGHT -> R.drawable.sym_light_mode; Appearance.DARK -> R.drawable.sym_dark_mode } },
                ) { Themes.choose(ctx, look.copy(appearance = it)) }
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.look_contrast), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val wallpaper = info.theme == ThemeId.WALLPAPER
                Connected(
                    Contrast.entries, look.contrast, enabled = !wallpaper,
                    label = { stringResource(when (it) { Contrast.STANDARD -> R.string.look_standard; Contrast.MEDIUM -> R.string.look_medium; Contrast.HIGH -> R.string.look_high }) },
                ) { Themes.choose(ctx, look.copy(contrast = it)) }
                if (wallpaper) Text(stringResource(R.string.look_contrast_wallpaper), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * One theme as a card painted in its own colours: a swatch disc of its three accents (as Android's own colour
 * picker shows them), the name and its character. The chosen one wears a check and its disc grows a little.
 */
@Composable
private fun ThemeCard(id: ThemeId, selected: Boolean, dark: Boolean, contrast: Contrast, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val p = remember(id, dark, contrast) { Themes.palette(ctx, id, dark, contrast) }
    fun c(r: ColorRole) = Color(p[r])
    val grow by animateFloatAsState(if (selected) 1.06f else 1f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "theme.grow")
    val name = stringResource(themeName(id))
    val blurb = stringResource(if (id == ThemeId.WALLPAPER && !Themes.dynamicAvailable) R.string.theme_wallpaper_old else themeBlurb(id))
    val spoken = if (selected) stringResource(R.string.a11y_theme_in_use, name, blurb) else stringResource(R.string.a11y_theme, name, blurb)
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = c(ColorRole.SURFACE_CONTAINER_HIGH),
        border = if (selected) BorderStroke(3.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier
            .width(148.dp)
            .selectable(selected, onClick = onClick, role = Role.RadioButton)
            .semantics(mergeDescendants = true) { contentDescription = spoken },
    ) {
        Column(Modifier.padding(14.dp)) {
            Box(Modifier.fillMaxWidth().height(88.dp), contentAlignment = Alignment.Center) {
                Swatch(c(ColorRole.PRIMARY), c(ColorRole.SECONDARY), c(ColorRole.TERTIARY), selected, c(ColorRole.ON_PRIMARY_CONTAINER), c(ColorRole.PRIMARY_CONTAINER), Modifier.size(72.dp).scale(grow))
            }
            Spacer(Modifier.height(10.dp))
            Text(name, style = MaterialTheme.typography.titleMediumEmphasized, color = c(ColorRole.ON_SURFACE), maxLines = 1)
            Text(blurb, style = MaterialTheme.typography.bodySmall, color = c(ColorRole.ON_SURFACE_VARIANT), maxLines = 3, overflow = TextOverflow.Ellipsis, minLines = 3)
        }
    }
}

/** A disc split into the three accents: [top] over [left] and [right]; [selected] adds a check on [checkBg]. */
@Composable
private fun Swatch(top: Color, left: Color, right: Color, selected: Boolean, check: Color, checkBg: Color, modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            drawArc(top, 180f, 180f, useCenter = true)
            drawArc(left, 90f, 90f, useCenter = true)
            drawArc(right, 0f, 90f, useCenter = true)
        }
        if (selected) {
            Box(Modifier.size(32.dp).background(checkBg, CircleShape), contentAlignment = Alignment.Center) {
                Sym(R.drawable.sym_check, tint = check, size = 20.dp)
            }
        }
    }
}

/** Name of [id]. */
fun themeName(id: ThemeId): Int = when (id) {
    ThemeId.WALLPAPER -> R.string.theme_wallpaper
    ThemeId.EMBER -> R.string.theme_ember
    ThemeId.TIDE -> R.string.theme_tide
    ThemeId.FERN -> R.string.theme_fern
    ThemeId.ORCHID -> R.string.theme_orchid
    ThemeId.SAFFRON -> R.string.theme_saffron
    ThemeId.LAGOON -> R.string.theme_lagoon
    ThemeId.BUBBLEGUM -> R.string.theme_bubblegum
    ThemeId.NEBULA -> R.string.theme_nebula
    ThemeId.GRAPHITE -> R.string.theme_graphite
}

private fun themeBlurb(id: ThemeId): Int = when (id) {
    ThemeId.WALLPAPER -> R.string.theme_wallpaper_blurb
    ThemeId.EMBER -> R.string.theme_ember_blurb
    ThemeId.TIDE -> R.string.theme_tide_blurb
    ThemeId.FERN -> R.string.theme_fern_blurb
    ThemeId.ORCHID -> R.string.theme_orchid_blurb
    ThemeId.SAFFRON -> R.string.theme_saffron_blurb
    ThemeId.LAGOON -> R.string.theme_lagoon_blurb
    ThemeId.BUBBLEGUM -> R.string.theme_bubblegum_blurb
    ThemeId.NEBULA -> R.string.theme_nebula_blurb
    ThemeId.GRAPHITE -> R.string.theme_graphite_blurb
}

/**
 * An M3 Expressive connected button group of toggle buttons: one choice of [choices], the chosen one squared off
 * (M3: selected toggle buttons change shape), the group 2 dp apart.
 */
@Composable
fun <T> Connected(
    choices: List<T>,
    chosen: T,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ((T) -> Int)? = null,
    label: @Composable (T) -> String,
    onChoose: (T) -> Unit,
) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        choices.forEachIndexed { i, c ->
            val shapes = when (i) {
                0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                choices.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
            }
            ToggleButton(
                checked = c == chosen,
                onCheckedChange = { if (it) onChoose(c) },
                enabled = enabled,
                shapes = shapes,
                modifier = Modifier.weight(1f).semantics { this.role = Role.RadioButton },
            ) {
                if (icon != null) {
                    Sym(icon(c), size = 18.dp)
                    Spacer(Modifier.width(6.dp))
                }
                Text(label(c), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

// ---------------------------------------------------------------- gallery

@Composable
private fun Shelves(shelf: Shelf, counts: Map<Shelf, Int>, onShelf: (Shelf) -> Unit) {
    Connected(Shelf.entries, shelf, label = { s ->
        stringResource(when (s) { Shelf.ALL -> R.string.shelf_all; Shelf.SMALL -> R.string.shelf_small; Shelf.WIDE -> R.string.shelf_wide; Shelf.LARGE -> R.string.shelf_large }) + " " + (counts[s] ?: 0)
    }, onChoose = onShelf)
}

/** A preview painted by the real renderer, refreshed when its inputs change (live data at most every 2 s). */
@Composable
fun rememberPreview(printer: PreviewPrinter, key: String, kind: Kind, scene: Scene, frame: Frame, nowMs: Long, live: Boolean): Pair<ImageBitmap?, String> {
    val density = LocalDensity.current.density
    var art by remember(key) { mutableStateOf<ImageBitmap?>(null) }
    var said by remember(key) { mutableStateOf("") }
    val bucket = if (live) nowMs / LIVE_PREVIEW_MS else 0L
    val look = LocalLook.current
    LaunchedEffect(key, scene.options, bucket, look) {
        printer.request(key, kind, scene, frame, nowMs, density) { bmp, d ->
            art = bmp.asImageBitmap()
            said = d
        }
    }
    return art to said
}

private const val LIVE_PREVIEW_MS = 2_000L

@Composable
private fun GalleryCard(item: GalleryItem, scene: Scene, nowMs: Long, live: Boolean, printer: PreviewPrinter, modifier: Modifier, onPin: () -> Unit, onCustomise: () -> Unit) {
    val entry = WidgetCatalog.of(item.kind)
    val frame = item.kind.preview
    val (art, said) = rememberPreview(printer, item.kind.name, item.kind, scene, frame, nowMs, live)
    val (cols, rows) = Shelves.cells(frame)
    val title = stringResource(entry.title)
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(16.dp).animateContentSize()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.large)
                    .padding(12.dp),
                contentAlignment = Alignment.Center,
            ) {
                val ratio = frame.w / frame.h
                val maxW = if (frame.w <= SMALL_W) 0.6f else 1f
                Box(Modifier.fillMaxWidth(maxW).aspectRatio(ratio)) {
                    art?.let { Image(it, stringResource(R.string.a11y_preview, title, said), Modifier.fillMaxWidth().aspectRatio(ratio)) }
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                    Text(
                        stringResource(R.string.gallery_size, cols, rows) + (item.placed?.takeIf { it > 0 }?.let { " · " + pluralStringResource(R.plurals.gallery_placed, it, it) } ?: ""),
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(stringResource(entry.blurb), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onPin, modifier = Modifier.weight(1f)) {
                    Sym(R.drawable.sym_add_to_home_screen, size = 18.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.btn_pin))
                }
                FilledTonalButton(onClick = onCustomise, modifier = Modifier.weight(1f)) {
                    Sym(R.drawable.sym_tune, size = 18.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.btn_customise))
                }
            }
        }
    }
}

private const val SMALL_W = 200f

// ---------------------------------------------------------------- customise

/**
 * The customise sheet: the widget drawn live as its options change, one row of choices per option in the kind's
 * schema, then Save (the start for new widgets of this kind), Pin with this look, and Back to the default look.
 */
@Composable
private fun CustomiseSheet(
    entry: CatalogEntry,
    initial: WidgetOptions,
    base: Scene,
    nowMs: Long,
    printer: PreviewPrinter,
    onDismiss: () -> Unit,
    onSave: (WidgetOptions) -> Unit,
    onPin: (WidgetOptions) -> Unit,
) {
    var sheet by remember(entry) { mutableStateOf(OptionSheet(entry.kind, initial)) }
    // Skips the half-open stop: the sheet opens fully so the preview and every option show at once.
    val state = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding()) {
            Text(stringResource(R.string.sheet_kicker), style = MaterialTheme.typography.labelLargeEmphasized, color = MaterialTheme.colorScheme.primary)
            Text(stringResource(entry.title), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(16.dp))
            val frame = entry.kind.preview
            val (art, _) = rememberPreview(printer, "sheet.${entry.kind.name}", entry.kind, base.copy(options = sheet.options), frame, nowMs, live = true)
            Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.extraLarge).padding(16.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.fillMaxWidth(if (frame.w <= SMALL_W) 0.6f else 1f).aspectRatio(frame.w / frame.h)) {
                    art?.let { Image(it, stringResource(R.string.cfg_preview), Modifier.fillMaxWidth().aspectRatio(frame.w / frame.h)) }
                }
            }
            Spacer(Modifier.height(20.dp))
            OptionRows(sheet) { k, c -> sheet = sheet.choose(k, c) }
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.sheet_explain), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))
            Button(onClick = { onPin(sheet.options) }, modifier = Modifier.fillMaxWidth().height(ButtonDefaults.MediumContainerHeight), contentPadding = ButtonDefaults.MediumContentPadding) {
                Sym(R.drawable.sym_add_to_home_screen, size = 20.dp)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.sheet_pin), style = MaterialTheme.typography.titleMediumEmphasized)
            }
            Spacer(Modifier.height(8.dp))
            FilledTonalButton(onClick = { onSave(sheet.options) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.sheet_save)) }
            TextButton(onClick = { sheet = OptionSheet(entry.kind, initial, WidgetOptions()) }, modifier = Modifier.fillMaxWidth(), enabled = sheet.options != WidgetOptions()) {
                Text(stringResource(R.string.sheet_reset))
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** One labelled row of choices per option: a connected group for up to four choices, chips beyond. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OptionRows(sheet: OptionSheet, onChoose: (OptionKey, Enum<*>) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        sheet.rows.forEach { row ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(optionTitle(row.key)), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (row.choices.size <= CONNECTED_MAX) {
                    Connected(row.choices, row.chosen, label = { stringResource(choiceLabel(it)) }) { onChoose(row.key, it) }
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        row.choices.forEach { c ->
                            val on = c == row.chosen
                            FilterChip(
                                selected = on,
                                onClick = { onChoose(row.key, c) },
                                label = { Text(stringResource(choiceLabel(c))) },
                                leadingIcon = if (on) ({ Sym(R.drawable.sym_check, size = FilterChipDefaults.IconSize) }) else null,
                                shape = if (on) MaterialTheme.shapes.medium else CircleShape,
                            )
                        }
                    }
                }
            }
        }
    }
}

private const val CONNECTED_MAX = 4

/** The title of an option row. */
fun optionTitle(k: OptionKey): Int = when (k) {
    OptionKey.ACCENT -> R.string.cfg_ink
    OptionKey.GAUGE -> R.string.cfg_style
    OptionKey.FIGURE -> R.string.cfg_figure
    OptionKey.WINDOW -> R.string.cfg_window
    OptionKey.DENSITY -> R.string.cfg_density
    OptionKey.THEME -> R.string.cfg_theme
}

/** The label of one choice. */
fun choiceLabel(c: Enum<*>): Int = when (c) {
    Accent.PRIMARY -> R.string.accent_primary
    Accent.SECONDARY -> R.string.accent_secondary
    Accent.TERTIARY -> R.string.accent_tertiary
    GaugeStyle.RING -> R.string.gauge_ring
    GaugeStyle.WAVE -> R.string.gauge_wave
    GaugeStyle.BAR -> R.string.gauge_bar
    Figure.CPU -> R.string.chip_cpu
    Figure.RAM -> R.string.chip_ram
    Figure.GPU -> R.string.chip_gpu
    Figure.BATTERY -> R.string.chip_bat
    Figure.DISK -> R.string.chip_disk
    Figure.GPU_TEMP -> R.string.chip_gpu_temp
    Figure.GPU_POWER -> R.string.chip_gpu_power
    Figure.WIFI -> R.string.chip_wifi
    SparkWindow.S30 -> R.string.chip_30s
    SparkWindow.S60 -> R.string.chip_60s
    SparkWindow.S120 -> R.string.chip_120s
    Density.COMPACT -> R.string.chip_compact
    Density.DETAILED -> R.string.chip_detailed
    ThemeChoice.APP -> R.string.chip_theme_app
    is ThemeChoice -> themeName(requireNotNull(c.fixed))
    else -> R.string.chip_unknown
}

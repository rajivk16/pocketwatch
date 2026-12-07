package io.github.rajivk16.pocketwatch.ui.state

import io.github.rajivk16.pocketwatch.data.LaptopView
import io.github.rajivk16.pocketwatch.model.LaptopState
import io.github.rajivk16.pocketwatch.widget.layout.Kind
import io.github.rajivk16.pocketwatch.widget.layout.SampleState
import io.github.rajivk16.pocketwatch.widget.layout.Samples
import io.github.rajivk16.pocketwatch.widget.options.OptionKey
import io.github.rajivk16.pocketwatch.widget.options.WidgetOptions

/** One widget in the gallery: its kind, how many are placed (null if the launcher cannot tell) and its options. */
data class GalleryItem(val kind: Kind, val placed: Int?, val options: WidgetOptions)

/** The data a preview prints: the real view when live, samples otherwise (and says which). */
data class PreviewSource(val view: LaptopView, val live: Boolean)

/** The gallery: every widget, plus a count of everything placed. */
data class GalleryModel(val items: List<GalleryItem>) {
    /** Widgets of this app on the home screen, or null if unknown. */
    val placedTotal: Int? get() = if (items.any { it.placed == null }) null else items.sumOf { it.placed ?: 0 }

    companion object {
        /** The gallery for [kinds], with placed counts from [placed] and options from [defaults]. */
        fun of(kinds: List<Kind>, placed: (Kind) -> Int?, defaults: (Kind) -> WidgetOptions) =
            GalleryModel(kinds.map { GalleryItem(it, placed(it), defaults(it)) })

        /** Live data for previews when the laptop is live, else the samples (clearly named "SAMPLE-LAPTOP"). */
        fun source(view: LaptopView, nowMs: Long): PreviewSource =
            if (view.state == LaptopState.LIVE && view.stats != null) PreviewSource(view, live = true)
            else PreviewSource(Samples.view(SampleState.LIVE, nowMs), live = false)
    }
}

/** One option row of the customisation sheet: its key, choices and which is chosen. */
data class OptionRow(val key: OptionKey, val choices: List<Enum<*>>, val chosen: Enum<*>)

/**
 * The customisation sheet for one [kind]: the options its schema lists, editable, starting from [initial].
 * Immutable; [choose] returns the next sheet.
 */
data class OptionSheet(val kind: Kind, val initial: WidgetOptions, val options: WidgetOptions = initial) {
    /** One row per option in the kind's schema, in schema order. */
    val rows: List<OptionRow> get() = kind.options.map { OptionRow(it, it.choices, it.get(options)) }

    /** True when something differs from [initial]. */
    val changed: Boolean get() = options != initial

    /** The sheet with [choice] chosen for [key]; keys outside the kind's schema are ignored. */
    fun choose(key: OptionKey, choice: Enum<*>): OptionSheet =
        if (key !in kind.options) this else copy(options = key.set(options, choice))

    /** Back to what the sheet opened with. */
    fun reset(): OptionSheet = copy(options = initial)
}

package io.github.rajivk16.pocketwatch.widget.kit

/**
 * A text style for widgets: Google Sans Flex (or Google Sans Code when [mono]) at [size] dp and variable [weight]
 * (100 to 1000), [width] (`wdth`, 75 to 125), with tabular figures. The roundness comes from the theme.
 */
data class Type(val size: Float, val weight: Int, val mono: Boolean = false, val width: Float = 100f, val tracking: Float = 0f) {
    /** The same style at another size. */
    fun at(size: Float) = copy(size = size)

    companion object {
        // Three weights, as in the app: 400 to read, 500 for labels and titles, 600 for figures and emphasis.
        // Tracking (em) tightens as type grows: small labels open up a touch, figures close in.

        /** Widget titles (the header name): 14, medium. */
        val TITLE = Type(14f, 500)

        /** Headlines that size to fit ("Running warm", "Working"): medium, tracked in. */
        val HEADLINE = Type(18f, 500, tracking = -0.01f)

        /** M3 label large. */
        val LABEL_LARGE = Type(14f, 500)

        /** M3 label medium. */
        val LABEL = Type(12f, 500, tracking = 0.02f)

        /** M3 label medium, emphasized (values in fact rows, chip text). */
        val LABEL_STRONG = Type(12f, 600, tracking = 0.01f)

        /** M3 label small. */
        val SMALL = Type(11f, 500, tracking = 0.03f)

        /** M3 body medium. */
        val BODY = Type(14f, 400)

        /** M3 body small. */
        val BODY_SMALL = Type(12f, 400, tracking = 0.01f)

        /** Display figures: semibold, tabular, tracked in (the numerals of every widget). */
        val FIGURE = Type(40f, 600, tracking = -0.02f)

        /** Mono, for run output. */
        val MONO = Type(11f, 400, mono = true)

        /** Google Sans Flex's height of capitals and figures, as a share of the size. */
        const val CAP = 0.72f

        /** Room kept below the baseline for descenders, as a share of the size. */
        const val DESCENT = 0.22f
    }
}

/** Measures text in widget styles. The app measures with Android's text engine; tests use a fixed advance. */
fun interface TextMeasurer {
    /** The advance width of [text] in [type], in dp. */
    fun width(text: String, type: Type): Float
}

/** Horizontal alignment of a run against its x. */
enum class Align { START, CENTER, END }

/** Sets text: fits runs into widths (ellipsising), and finds the size that makes a figure fill a width. */
class Typesetter(private val m: TextMeasurer) {
    /** The width of [text] in [type]. */
    fun width(text: String, type: Type): Float = m.width(text, type)

    /** The height of capitals and figures in [type]. */
    fun cap(type: Type): Float = type.size * Type.CAP

    /**
     * A run of [text] at [x] (its start, centre or end by [align]) on [baseline], shortened with an ellipsis to fit
     * [maxWidth]; null when not even one letter fits.
     */
    fun run(text: String, x: Float, baseline: Float, type: Type, tint: Tint, maxWidth: Float, align: Align = Align.START, figures: Boolean = false): Glyphs? {
        if (text.isEmpty() || maxWidth <= 0f) return null
        val fitted = fit(text, type, maxWidth) ?: return null
        val w = m.width(fitted, type)
        val left = when (align) {
            Align.START -> x
            Align.CENTER -> x - w / 2f
            Align.END -> x - w
        }
        val descent = if (figures) type.size * FIGURE_DESCENT else type.size * Type.DESCENT
        return Glyphs(fitted, left, baseline, type, tint, w, cap(type), descent)
    }

    /** [text] whole when it fits [maxWidth], else cut and ended with an ellipsis, or null. */
    fun fit(text: String, type: Type, maxWidth: Float): String? {
        if (m.width(text, type) <= maxWidth) return text
        var end = text.length - 1
        while (end > 0) {
            val cut = text.substring(0, end).trimEnd() + ELLIPSIS
            if (m.width(cut, type) <= maxWidth) return cut
            end--
        }
        return null
    }

    /** The largest size at most [max] (and at least [min]) at which [text] fits [width] in [type]. */
    fun sizeToFit(text: String, type: Type, width: Float, max: Float, min: Float = MIN_SIZE): Float {
        val atOne = m.width(text, type.at(1f)).coerceAtLeast(EPS)
        return (width / atOne).coerceIn(min, max)
    }

    private companion object {
        const val ELLIPSIS = "…"
        const val MIN_SIZE = 8f
        const val EPS = 0.001f
        const val FIGURE_DESCENT = 0.02f
    }
}

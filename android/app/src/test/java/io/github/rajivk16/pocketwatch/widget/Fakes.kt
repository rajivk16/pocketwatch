package io.github.rajivk16.pocketwatch.widget

import io.github.rajivk16.pocketwatch.widget.kit.TextMeasurer
import io.github.rajivk16.pocketwatch.widget.kit.Type
import io.github.rajivk16.pocketwatch.widget.layout.Env
import io.github.rajivk16.pocketwatch.widget.layout.Word
import io.github.rajivk16.pocketwatch.widget.layout.Words
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/**
 * A fixed-width measurer: every character advances the same share of an em (a little wider than Google Sans
 * Flex's average, heavier weights wider still), so a layout that fits here fits on the phone.
 */
object FixedMeasurer : TextMeasurer {
    private const val ADVANCE = 0.56f
    private const val MONO_ADVANCE = 0.6f
    private const val WEIGHT_SPREAD = 0.04f
    private const val REGULAR = 400f
    private const val HEAVY_SPAN = 500f

    override fun width(text: String, type: Type): Float {
        val base = if (type.mono) MONO_ADVANCE else ADVANCE + WEIGHT_SPREAD * ((type.weight - REGULAR) / HEAVY_SPAN)
        return text.length * type.size * (base + type.tracking)
    }
}

/** The real widget words, read from the same XML the app ships. */
object XmlWords : Words {
    private val table: Map<String, String> by lazy {
        val file = File("src/main/res/values/strings_widget.xml")
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("string")
        (0 until nodes.length).associate { i ->
            val n = nodes.item(i)
            n.attributes.getNamedItem("name").nodeValue to unescape(n.textContent)
        }
    }

    /** Names of every string in the file. */
    val names: Set<String> get() = table.keys

    private fun unescape(s: String) = s.replace("\\n", "\n").replace("\\'", "'")

    override fun get(word: Word, vararg args: Any): String {
        val raw = table["pw_" + word.name.lowercase()] ?: error("no string for $word")
        return if (args.isEmpty()) raw else String.format(Locale.ROOT, raw, *args)
    }
}

/** A fixed moment: 2026-11-26 16:21 UTC. */
const val NOW = 1_795_710_060_000L

/** The test environment at [now], with corner [radius]. */
fun testEnv(now: Long = NOW, radius: Float = Env.DEFAULT_RADIUS) = Env(FixedMeasurer, XmlWords, now, { "4:21 PM" }, radius)

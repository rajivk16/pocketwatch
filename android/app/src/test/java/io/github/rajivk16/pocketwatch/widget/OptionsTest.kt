package io.github.rajivk16.pocketwatch.widget

import io.github.rajivk16.pocketwatch.widget.layout.Kind
import io.github.rajivk16.pocketwatch.widget.options.Accent
import io.github.rajivk16.pocketwatch.widget.options.Density
import io.github.rajivk16.pocketwatch.widget.options.Figure
import io.github.rajivk16.pocketwatch.widget.options.GaugeStyle
import io.github.rajivk16.pocketwatch.widget.options.KeyValue
import io.github.rajivk16.pocketwatch.widget.options.OptionKey
import io.github.rajivk16.pocketwatch.widget.options.OptionStore
import io.github.rajivk16.pocketwatch.widget.options.ThemeChoice
import io.github.rajivk16.pocketwatch.widget.options.WidgetOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class MapKeyValue : KeyValue {
    val map = HashMap<String, String>()
    override fun get(key: String): String? = map[key]
    override fun put(entries: Map<String, String?>) {
        for ((k, v) in entries) if (v == null) map.remove(k) else map[k] = v
    }
}

class OptionsTest {
    @Test fun everyOptionReadsAndWritesEachOfItsChoices() {
        for (key in OptionKey.entries) for (choice in key.choices) {
            val o = key.set(WidgetOptions(), choice)
            assertEquals("$key $choice", choice, key.get(o))
            assertEquals(choice, key.parse(choice.name))
        }
        assertEquals(WidgetOptions(), OptionKey.ACCENT.set(WidgetOptions(), Figure.GPU))
    }

    @Test fun schemasOfferWhatEachWidgetUses() {
        for (kind in Kind.entries) {
            assertTrue("$kind offers a theme", OptionKey.THEME in kind.options)
            assertTrue("$kind offers an accent", OptionKey.ACCENT in kind.options)
        }
        assertTrue(OptionKey.FIGURE in Kind.PULSE.options)
        assertFalse(OptionKey.FIGURE in Kind.VITALS.options)
    }

    @Test fun savedOptionsComeBackPerWidget() {
        val store = OptionStore(MapKeyValue())
        val mine = WidgetOptions(accent = Accent.TERTIARY, gauge = GaugeStyle.WAVE, figure = Figure.WIFI, density = Density.COMPACT, theme = ThemeChoice.NEBULA)
        store.save(7, mine)
        assertEquals(mine, store.get(7))
        assertEquals(WidgetOptions(), store.get(8))
        assertTrue(store.has(7))
        assertFalse(store.has(8))
    }

    @Test fun aNewWidgetStartsFromItsKindsDefaultsAndAPlacedOneKeepsItsOwn() {
        val store = OptionStore(MapKeyValue())
        val d = WidgetOptions(accent = Accent.SECONDARY)
        store.saveDefaults(Kind.PULSE, d)
        assertEquals(d, store.forWidget(3, Kind.PULSE))
        assertEquals(WidgetOptions(), store.forWidget(3, Kind.VITALS))
        val own = WidgetOptions(gauge = GaugeStyle.BAR)
        store.save(3, own)
        assertEquals(own, store.forWidget(3, Kind.PULSE))
    }

    @Test fun unknownStoredChoicesFallBackToDefaults() {
        val kv = MapKeyValue()
        kv.map["5.v"] = "6"
        kv.map["5.accent"] = "RED"
        kv.map["5.gauge"] = "DOTS"
        assertEquals(WidgetOptions(), OptionStore(kv).get(5))
    }

    @Test fun forgettingAWidgetRemovesItsKeys() {
        val kv = MapKeyValue()
        val store = OptionStore(kv)
        store.save(9, WidgetOptions(accent = Accent.TERTIARY))
        store.forget(intArrayOf(9))
        assertTrue(kv.map.keys.none { it.startsWith("9.") })
    }
}

package io.github.rajivk16.pocketwatch.widget

import io.github.rajivk16.pocketwatch.widget.kit.Box
import io.github.rajivk16.pocketwatch.widget.kit.Type
import io.github.rajivk16.pocketwatch.widget.kit.Typesetter
import io.github.rajivk16.pocketwatch.widget.layout.Band
import io.github.rajivk16.pocketwatch.widget.layout.Flow
import io.github.rajivk16.pocketwatch.widget.layout.Frame
import io.github.rajivk16.pocketwatch.widget.layout.NetworkLayout
import io.github.rajivk16.pocketwatch.widget.layout.Readings
import io.github.rajivk16.pocketwatch.widget.layout.Sizing
import io.github.rajivk16.pocketwatch.widget.layout.Word
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FlowTest {
    @Test fun bandsFitTopDownAndGrowToTheirMax() {
        val s = Flow.stack(0f, 100f, listOf(Band("a", 10f, 30f, slack = 0f), Band("b", 10f, 20f, gap = 5f, slack = 0f)), tailSlack = 1f)
        assertEquals(0f, s.getValue("a").top, 0.01f)
        assertEquals(30f, s.getValue("a").height, 0.01f)
        assertEquals(20f, s.getValue("b").height, 0.01f)
    }

    @Test fun theLowestPriorityGivesWayFirstAndGroupsGoTogether() {
        val bands = listOf(
            Band("keep", 40f), Band("x.spark", 20f, priority = 5, group = "spark"),
            Band("y.spark", 20f, priority = 5, group = "spark"), Band("footer", 20f, priority = 3),
        )
        assertEquals(setOf("keep", "x.spark", "y.spark", "footer"), Flow.stack(0f, 100f, bands).keys)
        assertEquals(setOf("keep", "x.spark", "y.spark"), Flow.stack(0f, 85f, bands).keys)
        assertEquals(setOf("keep"), Flow.stack(0f, 60f, bands).keys)
    }

    @Test fun leftoverSpaceIsSpreadBySlackNotLeftAsABand() {
        val s = Flow.stack(0f, 100f, listOf(Band("a", 10f, slack = 0f), Band("b", 10f, slack = 1f)))
        assertEquals(0f, s.getValue("a").top, 0.01f)
        assertEquals(100f, s.getValue("b").bottom, 0.01f)
    }

    @Test fun requiredBandsAreSqueezedWhenNothingElseCanGo() {
        val s = Flow.stack(0f, 30f, listOf(Band("a", 20f), Band("b", 20f)))
        assertTrue(s.getValue("b").bottom <= 30.01f)
    }
}

class TypesetterTest {
    private val ts = Typesetter(FixedMeasurer)
    private val type = Type(10f, 400, mono = true)

    @Test fun fitShortensWithAnEllipsisUntilItFits() {
        assertEquals("ABCDEF", ts.fit("ABCDEF", type, 60f))
        assertEquals("ABC…", ts.fit("ABCDEF", type, 24f))
        assertNull(ts.fit("ABCDEF", type, 2f))
    }

    @Test fun runsFitTheirWidthAndAlign() {
        val r = ts.run("Processor", 100f, 20f, Type.LABEL, io.github.rajivk16.pocketwatch.widget.kit.Tint(io.github.rajivk16.pocketwatch.theme.Role.ON_SURFACE), 40f, io.github.rajivk16.pocketwatch.widget.kit.Align.END)
        requireNotNull(r)
        assertTrue(r.width <= 40f)
        assertEquals(100f, r.x + r.width, 0.01f)
    }

    @Test fun sizeToFitSolvesForTheWidth() {
        val s = ts.sizeToFit("ABCD", type, 24f, 40f)
        assertEquals(10f, s, 0.01f)
        assertEquals(12f, ts.sizeToFit("ABCD", type, 1000f, 12f), 0.01f)
    }
}

class SizingTest {
    @Test fun picksThePortraitOrLandscapeSize() {
        val sizes = listOf(Frame(360f, 190f), Frame(420f, 150f))
        assertEquals(Frame(360f, 190f), Sizing.pick(sizes, 0f, 0f, 0f, 0f, portrait = true))
        assertEquals(Frame(420f, 150f), Sizing.pick(sizes, 0f, 0f, 0f, 0f, portrait = false))
        assertEquals(Frame(300f, 200f), Sizing.pick(emptyList(), 300f, 120f, 400f, 200f, portrait = true))
        assertEquals(Frame(400f, 120f), Sizing.pick(emptyList(), 300f, 120f, 400f, 200f, portrait = false))
        assertEquals(Frame(Sizing.MIN_SIDE, Sizing.MIN_SIDE), Sizing.pick(emptyList(), 0f, 0f, 0f, 0f, portrait = true))
    }

    @Test fun densityDropsOnlyToKeepTheBitmapInBudget() {
        assertEquals(2.625f, Sizing.density(Frame(180f, 110f), 2.625f, Sizing.MAX_PIXELS), 0.001f)
        val d = Sizing.density(Frame(360f, 400f), 3.5f, Sizing.MAX_PIXELS)
        assertTrue(360 * d * 400 * d <= Sizing.MAX_PIXELS + 1)
        assertEquals(Sizing.MIN_DENSITY, Sizing.density(Frame(2000f, 2000f), 3f, 10_000L), 0.001f)
        assertEquals(1_000_000L, Sizing.budget(1080, 2400))
        assertEquals(240_000L, Sizing.budget(480, 1000))
    }
}

class GeometryTest {
    @Test fun touchingBoxesDoNotOverlap() {
        assertFalse(Box(0f, 0f, 10f, 10f).overlaps(Box(10f, 0f, 20f, 10f)))
        assertTrue(Box(0f, 0f, 10f, 10f).overlaps(Box(9f, 9f, 20f, 20f)))
        assertEquals(Box(4f, 4f, 6f, 6f), Box.square(5f, 5f, 2f))
    }
}

class WordsTest {
    @Test fun everyWordHasItsStringAndEveryStringItsWord() {
        val names = Word.entries.map { "pw_" + it.name.lowercase() }.toSet()
        assertEquals(emptySet<String>(), names - XmlWords.names)
        assertEquals(emptySet<String>(), XmlWords.names - names)
    }

    @Test fun formattedWordsTakeTheirArguments() {
        assertEquals("Live · 42 ms", XmlWords.get(Word.STAMP_LIVE_MS, 42L))
        assertEquals("Disk 14%", XmlWords.get(Word.FOOT_DISK, "14"))
        assertEquals("Processor 42% · memory 61%", XmlWords.get(Word.LEDE_LOAD, 42, 61))
    }

    @Test fun readingsNeverInventNumbers() {
        assertEquals(Readings.NONE, Readings.pct(null))
        assertEquals(Readings.NONE, Readings.pct(Double.NaN))
        assertEquals("100", Readings.pct(140.0))
        assertEquals("42", Readings.pct(41.6))
        assertEquals(Readings.NONE to "", Readings.rate(null))
        assertEquals("1.2" to "MB/s", Readings.rate(1.2 * 1024 * 1024 * 8 / 1000))
        assertEquals("3.4 GHz", Readings.clock(3400))
        assertNull(Readings.clock(0))
    }

    @Test fun networkPeaksAreNiceSteps() {
        assertEquals(100.0, NetworkLayout.nicePeak(100.0), 0.001)
        assertEquals(200.0, NetworkLayout.nicePeak(130.0), 0.001)
        assertEquals(5_000.0, NetworkLayout.nicePeak(4_100.0), 0.001)
        assertEquals(10_000.0, NetworkLayout.nicePeak(7_000.0), 0.001)
    }
}

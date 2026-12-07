package io.github.rajivk16.pocketwatch.ui.state

import io.github.rajivk16.pocketwatch.model.Stats
import io.github.rajivk16.pocketwatch.widget.layout.Frame
import io.github.rajivk16.pocketwatch.widget.layout.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConditionTest {
    private val live = Status(StatusKind.LIVE, 0L)

    private fun stats(
        cpu: Double = 20.0,
        ram: Double = 50.0,
        battery: Int? = 80,
        plugged: Boolean? = true,
        gpuTemp: Int? = null,
        claude: Int = 0,
    ) = Stats(
        host = "H", cpu = cpu, ram = ram, ramUsedGb = 8.0, ramTotalGb = 16.0, disk = 40.0, battery = battery, plugged = plugged,
        uptimeS = 3600, claudeTotal = claude, claudeActive = claude, topProc = "",
        gpu = gpuTemp?.let { Stats.Gpu("G", 10.0, 100, 1000, it) },
    )

    private fun headline(s: Stats?, status: Status = live) = Conditions.of(s, status).headline

    @Test fun loadDecidesTheVerdictWhenNothingIsWrong() {
        val table = listOf(
            0.0 to Headline.IDLING, 7.4 to Headline.IDLING, 8.0 to Headline.COOL, 29.0 to Headline.COOL,
            30.0 to Headline.WARM, 59.0 to Headline.WARM, 60.0 to Headline.HARD, 89.0 to Headline.HARD, 90.0 to Headline.FLAT_OUT,
        )
        for ((cpu, want) in table) assertEquals("cpu $cpu", want, headline(stats(cpu = cpu)))
    }

    @Test fun aWorkingClaudeSessionIsNeverIdling() {
        assertEquals(Headline.COOL, headline(stats(cpu = 2.0, claude = 1)))
    }

    @Test fun troubleOutranksLoad() {
        assertEquals(Headline.BATTERY, headline(stats(cpu = 95.0, battery = 12, plugged = false, gpuTemp = 90)))
        assertEquals(Headline.HOT, headline(stats(cpu = 95.0, gpuTemp = 85)))
        assertEquals(Headline.FLAT_OUT, headline(stats(cpu = 95.0, ram = 95.0)))
        assertEquals(Headline.MEMORY, headline(stats(cpu = 40.0, ram = 90.0)))
    }

    @Test fun aLowBatteryOnTheChargerIsNotNews() {
        assertEquals(Headline.COOL, headline(stats(battery = 5, plugged = true)))
        assertEquals(Headline.COOL, headline(stats(battery = null, plugged = null)))
    }

    @Test fun moodsInkTheVerdict() {
        assertEquals(Mood.CALM, Conditions.of(stats(cpu = 10.0), live).mood)
        assertEquals(Mood.WARM, Conditions.of(stats(cpu = 45.0), live).mood)
        assertEquals(Mood.ALERT, Conditions.of(stats(cpu = 99.0), live).mood)
    }

    @Test fun aStaleReadingNeverGetsALiveVerdict() {
        val s = stats(cpu = 99.0)
        assertEquals(Headline.QUIET, headline(s, Status(StatusKind.STALE, 20_000L)))
        assertEquals(Mood.GHOST, Conditions.of(s, Status(StatusKind.STALE, 20_000L)).mood)
        assertEquals(Headline.ASLEEP, headline(s, Status(StatusKind.ASLEEP, 120_000L)))
        assertEquals(Headline.OFF_WIFI, headline(s, Status(StatusKind.OFF_WIFI, null)))
        assertEquals(Headline.REPAIR, headline(s, Status(StatusKind.REPAIR, null)))
        assertEquals(Headline.LOCKED, headline(s, Status(StatusKind.LOCKED, null)))
        assertEquals(Headline.CONNECTING, headline(null, Status(StatusKind.CONNECTING, null)))
        assertFalse(Conditions.of(s, Status(StatusKind.ASLEEP, 1L)).live)
        assertTrue(Conditions.of(s, live).live)
    }

    @Test fun statesPrintInFullInkExceptAQuietReading() {
        assertEquals(Mood.CALM, Conditions.of(stats(), Status(StatusKind.ASLEEP, 1L)).mood)
        assertEquals(Mood.ALERT, Conditions.of(stats(), Status(StatusKind.REPAIR, null)).mood)
    }

    @Test fun factsAreWholeClampedFigures() {
        val c = Conditions.of(stats(cpu = 41.6, ram = 101.0, gpuTemp = 70, claude = 2), live)
        assertEquals(42, c.cpu)
        assertEquals(100, c.ram)
        assertEquals(70, c.gpuTempC)
        assertEquals(2, c.claudeWorking)
        assertEquals(null, Conditions.of(stats(cpu = Double.NaN), live).cpu)
    }

    @Test fun figuresSplitIntoNumeralAndUnit() {
        assertEquals(listOf(Part("52", "%")), Figures.percent(51.6))
        assertEquals(listOf(Part("100", "%")), Figures.percent(140.0))
        assertEquals(listOf(Part(Figures.DASH, "")), Figures.percent(null))
        assertEquals(listOf(Part("1.2", "MB/s")), Figures.split("1.2 MB/s"))
        assertEquals(listOf(Part("975", "B/s")), Figures.split("975 B/s"))
        assertEquals(listOf(Part("5", "d"), Part("12", "h")), Figures.split("5d 12h"))
        assertEquals(listOf(Part("45", "s")), Figures.split("45s"))
        assertEquals(listOf(Part("--", "")), Figures.split("--"))
        assertEquals(listOf(Part(Figures.DASH, "")), Figures.split(" "))
    }

    @Test fun shelvesSortTheEightWidgetsByFootprint() {
        assertEquals(Shelf.SMALL, Shelves.of(Frame(180f, 110f)))
        assertEquals(Shelf.WIDE, Shelves.of(Frame(360f, 190f)))
        assertEquals(Shelf.LARGE, Shelves.of(Frame(360f, 400f)))
        val counts = Shelves.counts(Kind.entries)
        assertEquals(Kind.entries.size, counts[Shelf.ALL])
        assertEquals(Kind.entries.size, counts.getValue(Shelf.SMALL) + counts.getValue(Shelf.WIDE) + counts.getValue(Shelf.LARGE))
        assertTrue(Shelves.shows(Shelf.LARGE, Kind.VITALS_XL))
        assertFalse(Shelves.shows(Shelf.SMALL, Kind.VITALS))
        assertEquals(4 to 2, Shelves.cells(Kind.VITALS.preview))
        assertEquals(2 to 2, Shelves.cells(Kind.CLAUDE.preview))
        assertEquals(4 to 4, Shelves.cells(Kind.VITALS_XL.preview))
    }
}

package io.github.rajivk16.pocketwatch.ui.state

import io.github.rajivk16.pocketwatch.data.History
import io.github.rajivk16.pocketwatch.model.Stats
import io.github.rajivk16.pocketwatch.ui.state.Attention.Concern
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GlanceTest {
    private val full = Stats(
        host = "x", cpu = 33.0, ram = 61.0, ramUsedGb = 9.8, ramTotalGb = 16.0, disk = 58.0, battery = 82,
        plugged = true, uptimeS = 200_000, claudeTotal = 0, claudeActive = 0, topProc = "code",
        gpu = Stats.Gpu("RTX", 12.0, 1000, 6000, 55), netDownKbps = 12_000.0, netUpKbps = 400.0, cpuTempC = 71.0,
        sensors = Stats.Sensors(cpuTempC = 71.0, cpuPackageW = null, fanRpm = listOf(2400), diskTempC = emptyList(), moboTempC = null, ageS = 0),
        drives = listOf(Stats.Drive("C:", 58.0, 300.0, 800.0)),
    )

    @Test fun fixedOrderWithEveryReading() {
        assertEquals(
            listOf(Readout.CPU, Readout.RAM, Readout.GPU, Readout.CPU_TEMP, Readout.FANS, Readout.DRIVE, Readout.DOWN, Readout.UP, Readout.BATTERY, Readout.UPTIME),
            Glance.of(full, History()).map { it.readout },
        )
    }

    @Test fun missingReadingsAreSkippedNotFaked() {
        val bare = full.copy(gpu = null, cpuTempC = null, sensors = null, battery = null, netDownKbps = null, netUpKbps = null, drives = emptyList(), disk = null)
        assertEquals(listOf(Readout.CPU, Readout.RAM, Readout.UPTIME), Glance.of(bare, History()).map { it.readout })
    }

    @Test fun valuesAndHeat() {
        val tiles = Glance.of(full.copy(cpuTempC = 91.0), History(cpu = listOf(1.0, 2.0))).associateBy { it.readout }
        assertEquals("33", tiles.getValue(Readout.CPU).value)
        assertEquals(listOf(1.0, 2.0), tiles.getValue(Readout.CPU).spark)
        assertEquals("91", tiles.getValue(Readout.CPU_TEMP).value)
        assertEquals(true, tiles.getValue(Readout.CPU_TEMP).hot)
        assertEquals("2400", tiles.getValue(Readout.FANS).value)
    }

    @Test fun whatACardOpens() {
        assertEquals(Readout.CPU_TEMP, Readout.forConcern(Concern.HOT))
        assertEquals(Readout.CPU, Readout.forConcern(Concern.CPU_BUSY))
        assertEquals(Readout.BATTERY, Readout.forConcern(Concern.BATTERY_LOW))
        assertNull(Readout.forConcern(Concern.DISK_FULL))
    }

    @Test fun onlyTemperaturesFitTheirScale() =
        assertEquals(listOf(Readout.CPU_TEMP), Readout.entries.filter { it.fitted })

    @Test fun onlyReadingsWithHistoryOpen() {
        assertEquals(listOf(Readout.CPU, Readout.RAM, Readout.GPU, Readout.CPU_TEMP, Readout.DOWN, Readout.UP, Readout.BATTERY),
            Readout.entries.filter { it.opens })
    }
}

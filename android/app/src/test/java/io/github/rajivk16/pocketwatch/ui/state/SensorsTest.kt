package io.github.rajivk16.pocketwatch.ui.state

import io.github.rajivk16.pocketwatch.model.Stats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SensorsTest {
    private val live = Status(StatusKind.LIVE, 0L)

    private fun stats(
        cpu: Double = 20.0,
        mhz: Int? = null,
        maxMhz: Int? = null,
        cpuTemp: Double? = null,
        gpu: Stats.Gpu? = null,
        sensors: Stats.Sensors? = null,
        helper: Stats.SensorHelper? = Stats.SensorHelper.NONE,
        hwinfo: Stats.Hwinfo? = Stats.Hwinfo.ABSENT,
        detail: Stats.BatteryDetail? = null,
        wifi: Stats.Wifi? = null,
    ) = Stats(
        host = "H", cpu = cpu, ram = 40.0, ramUsedGb = 6.0, ramTotalGb = 16.0, disk = 40.0, battery = 80, plugged = false,
        uptimeS = 60, claudeTotal = 0, claudeActive = 0, topProc = "", cpuMhz = mhz, cpuMhzMax = maxMhz, cpuTempC = cpuTemp,
        gpu = gpu, sensors = sensors, sensorHelper = helper, hwinfo = hwinfo, batteryDetail = detail, wifi = wifi, batterySecs = 5400,
    )

    private fun gpu(temp: Int? = 60, throttle: List<String> = emptyList(), power: Double? = 40.0, limit: Double? = 80.0) =
        Stats.Gpu("G", 30.0, 100, 1000, temp, power, limit, 1500, 2100, throttle, "P0")

    private fun sensors(cpuTemp: Double? = 70.0, source: Stats.SensorSource = Stats.SensorSource.HWINFO) =
        Stats.Sensors(cpuTemp, 15.0, listOf(2400), listOf(40), null, 1, source, listOf(Stats.Reading("Core Max", 73.0, "°C")))

    // ------------------------------------------------------------ the verdict

    @Test fun aHotProcessorIsTheHeadlineWhenTheHelperReportsIt() {
        val c = Conditions.of(stats(cpu = 20.0, cpuTemp = 93.4), live)
        assertEquals(Headline.HOT, c.headline)
        assertEquals(Cause.CPU_TEMP, c.cause)
        assertEquals(93, c.cpuTempC)
        assertEquals(Mood.ALERT, c.mood)
    }

    @Test fun aWarmProcessorOnLightLoadIsRunningWarm() {
        val c = Conditions.of(stats(cpu = 5.0, cpuTemp = 82.0), live)
        assertEquals(Headline.WARM, c.headline)
        assertEquals(Cause.CPU_TEMP, c.cause)
        assertEquals(Headline.IDLING, Conditions.of(stats(cpu = 5.0, cpuTemp = 55.0), live).headline)
    }

    @Test fun gpuHeatAndThermalSlowdownAreHot() {
        assertEquals(Cause.GPU_TEMP, Conditions.of(stats(gpu = gpu(temp = 86)), live).cause)
        val c = Conditions.of(stats(gpu = gpu(temp = 70, throttle = listOf("hw-thermal"))), live)
        assertEquals(Headline.HOT, c.headline)
        assertEquals(Cause.GPU_THERMAL, c.cause)
    }

    @Test fun idleAndPowerLimitsAreNotNews() {
        assertEquals(Headline.COOL, Conditions.of(stats(gpu = gpu(throttle = listOf("idle"))), live).headline)
        assertEquals(Headline.COOL, Conditions.of(stats(gpu = gpu(throttle = listOf("power"))), live).headline)
    }

    @Test fun aSlowClockUnderLoadIsHeldBack() {
        val c = Conditions.of(stats(cpu = 70.0, mhz = 1200, maxMhz = 2400), live)
        assertEquals(Headline.HELD_BACK, c.headline)
        assertEquals(50, c.clockPct)
        // turbo (above base) under load is not held back, and a slow clock while idle is normal
        assertEquals(Headline.HARD, Conditions.of(stats(cpu = 70.0, mhz = 3000, maxMhz = 2400), live).headline)
        assertEquals(Headline.COOL, Conditions.of(stats(cpu = 10.0, mhz = 800, maxMhz = 2400), live).headline)
        // without the base clock there is no ratio
        assertEquals(Headline.HARD, Conditions.of(stats(cpu = 70.0, mhz = 800), live).headline)
    }

    @Test fun flatOutOutranksHeldBack() {
        assertEquals(Headline.FLAT_OUT, Conditions.of(stats(cpu = 95.0, mhz = 1000, maxMhz = 2400), live).headline)
    }

    // ------------------------------------------------------------ derivations and formatting

    @Test fun derivations() {
        assertEquals(125, SensorFacts.clockPct(stats(mhz = 3000, maxMhz = 2400)))
        assertNull(SensorFacts.clockPct(stats(mhz = 3000)))
        assertNull(SensorFacts.clockPct(stats(mhz = 0, maxMhz = 2400)))
        assertEquals(Limit.THERMAL, SensorFacts.limit(listOf("power", "thermal")))
        assertEquals(Limit.POWER, SensorFacts.limit(listOf("idle", "power-brake")))
        assertEquals(Limit.HARDWARE, SensorFacts.limit(listOf("hw")))
        assertNull(SensorFacts.limit(listOf("idle", "app", "sync", "display")))
        assertEquals(listOf(0, 1, 1, 2, 4, 4), listOf(0, 1, 25, 26, 76, 100).map(SensorFacts::bars))
    }

    @Test fun formatting() {
        assertEquals("42.3 W", SensorFacts.watts(42.25))
        assertEquals("120 W", SensorFacts.watts(120.4))
        assertEquals("+24.5 W", SensorFacts.signedWatts(24.5))
        assertEquals("-14.2 W", SensorFacts.signedWatts(-14.2))
        assertEquals("0.0 W", SensorFacts.signedWatts(0.01))
        assertEquals("1.5 / 2.1 GHz", SensorFacts.ghz(1530, 2100))
        assertEquals("3.0 GHz", SensorFacts.ghz(2986, null))
        assertNull(SensorFacts.ghz(null, 2100))
        assertEquals("144 / 144 Mb/s", SensorFacts.link(144.4, 144.4))
        assertEquals("866 Mb/s", SensorFacts.link(866.0, null))
        assertNull(SensorFacts.link(null, null))
        assertEquals("44 GB", SensorFacts.gigabytes(44.1))
        assertEquals("71 °C", SensorFacts.reading(71.0, "°C"))
        assertEquals("3.1 W", SensorFacts.reading(3.14, "W"))
        assertEquals("2100 RPM", SensorFacts.reading(2100.4, "RPM"))
        assertEquals("5", SensorFacts.reading(5.0, ""))
    }

    @Test fun thePanelPrintsOnlyWhatIsReported() {
        val empty = SensorFacts.panel(stats(helper = null, hwinfo = null))
        assertTrue(empty.empty)
        val full = SensorFacts.panel(
            stats(
                mhz = 2986, maxMhz = 2400, cpuTemp = 70.0, gpu = gpu(throttle = listOf("thermal")), sensors = sensors(),
                detail = Stats.BatteryDetail(75.3, 44213, 58751, -14.2, 16.3), wifi = Stats.Wifi("Home", 93, 144.4, 144.4, "802.11n", "2.4 GHz"),
            ),
        )
        val g = requireNotNull(full.gpu)
        assertEquals(0.5, requireNotNull(g.powerShare), 1e-9)
        assertEquals(Limit.THERMAL, g.limit)
        assertTrue(g.hot)
        val c = requireNotNull(full.cpu)
        assertEquals(70, c.tempC)
        assertEquals(124, c.clockPct)
        assertEquals("3.0 GHz", c.clock)
        val b = requireNotNull(full.battery)
        assertEquals(75, b.healthPct)
        assertEquals("-14.2 W", b.rate)
        assertEquals(false, b.charging)
        assertEquals("1h 30m", b.left)
        assertEquals("44.2 / 58.8 Wh", b.capacity)
        assertEquals(4, requireNotNull(full.wifi).bars)
        assertEquals(listOf(ExtraSensor("Core Max", "73 °C")), full.extras)
        assertEquals(Stats.SensorSource.HWINFO, full.source)
        // a zero battery flow is no flow, not "-0.0 W"
        assertNull(requireNotNull(SensorFacts.panel(stats(detail = Stats.BatteryDetail(80.0, null, null, 0.0, null))).battery).rate)
    }

    @Test fun extraReadingsThatRepeatARowAreLeftOut() {
        val list = listOf(Stats.Reading("CPU Package", 70.0, "°C"), Stats.Reading("Fan #1", 2400.0, "RPM"), Stats.Reading("Hot Spot", 81.0, "°C"))
        val panel = SensorFacts.panel(stats(cpuTemp = 70.0, sensors = sensors().copy(list = list)))
        assertEquals(listOf(ExtraSensor("Hot Spot", "81 °C")), panel.extras)
    }

    // ------------------------------------------------------------ the Laptop tab's check

    @Test fun theReportSaysWhereEachReadingComesFrom() {
        val r = requireNotNull(SensorReports.of(stats(cpuTemp = 64.6, gpu = gpu(), sensors = sensors(64.6), hwinfo = Stats.Hwinfo.RUNNING)))
        val cpu = r.lines.first { it.check == SensorCheck.CPU_TEMP }
        assertEquals(SensorState.HWINFO, cpu.state)
        assertEquals("65°C", cpu.value)
        assertNull(r.hint)
        assertEquals(SensorState.AGENT, r.lines.first { it.check == SensorCheck.GPU }.state)
        assertEquals(SensorState.NOT_REPORTED, r.lines.first { it.check == SensorCheck.WIFI }.state)
        assertEquals(SensorState.HWINFO, r.lines.first { it.check == SensorCheck.FANS }.state)
        val file = requireNotNull(SensorReports.of(stats(cpuTemp = 50.0, sensors = sensors(50.0, Stats.SensorSource.FILE), helper = Stats.SensorHelper.OK)))
        assertEquals(SensorState.HELPER, file.lines.first().state)
    }

    @Test fun aMissingCpuTemperatureExplainsItself() {
        assertEquals(SensorState.NEEDS_HELPER, SensorReports.of(stats())?.hint)
        assertEquals(SensorState.HWINFO_STOPPED, SensorReports.of(stats(hwinfo = Stats.Hwinfo.NOT_RUNNING))?.hint)
        assertEquals(SensorState.HELPER_STALE, SensorReports.of(stats(helper = Stats.SensorHelper.STALE))?.hint)
        assertEquals(SensorState.OLD_AGENT, SensorReports.of(stats(helper = null, hwinfo = null))?.hint)
        val r = requireNotNull(SensorReports.of(stats()))
        assertFalse(r.lines.first().present)
        assertEquals(SensorState.NEEDS_HELPER, r.lines.first { it.check == SensorCheck.DISK_TEMP }.state)
        assertNull(SensorReports.of(null))
    }
}

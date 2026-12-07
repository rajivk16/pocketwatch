package io.github.rajivk16.pocketwatch.ui.state

import io.github.rajivk16.pocketwatch.data.History
import io.github.rajivk16.pocketwatch.model.Stats
import io.github.rajivk16.pocketwatch.ui.state.Attention.Concern
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AttentionTest {
    private val calm = Stats(
        host = "x", cpu = 12.0, ram = 40.0, ramUsedGb = 6.4, ramTotalGb = 16.0, disk = 50.0, battery = 80,
        plugged = true, uptimeS = 3600, claudeTotal = 0, claudeActive = 0, topProc = "code",
        top = listOf(Stats.Proc("chrome", 41.0, 1200)), topMem = listOf(Stats.Proc("chrome", 41.0, 5300)),
        cpuTempC = 61.0, drives = listOf(Stats.Drive("C:", 50.0, 400.0, 800.0)),
    )
    private val quiet = History(cpu = List(40) { 12.0 })

    private fun concerns(s: Stats, h: History = quiet) = Attention.of(s, h).map { it.concern }

    @Test fun calmHasNothing() = assertEquals(emptyList<Concern>(), concerns(calm))

    @Test fun hotNamesTheBusiestProcess() {
        val look = Attention.of(calm.copy(cpuTempC = 92.4), quiet).single()
        assertEquals(Concern.HOT, look.concern)
        assertEquals("92 °C", look.figure)
        assertEquals("chrome", look.cause)
    }

    @Test fun busyCpuMustLastThirtySeconds() {
        val busy = calm.copy(cpu = 97.0)
        assertEquals(emptyList<Concern>(), concerns(busy, History(cpu = List(29) { 12.0 } + List(11) { 96.0 })))
        assertEquals(listOf(Concern.CPU_BUSY), concerns(busy, History(cpu = List(10) { 12.0 } + List(30) { 96.0 })))
    }

    @Test fun ramFullNamesTheBiggestProcess() {
        val look = Attention.of(calm.copy(ram = 93.0), quiet).single()
        assertEquals(Concern.RAM_FULL, look.concern)
        assertEquals("chrome", look.cause)
    }

    @Test fun fullestDriveIsNamed() {
        val s = calm.copy(drives = listOf(Stats.Drive("C:", 60.0, 300.0, 800.0), Stats.Drive("D:", 95.5, 9.0, 200.0)))
        val look = Attention.of(s, quiet).single()
        assertEquals(Concern.DISK_FULL, look.concern)
        assertEquals("96 %", look.figure)
        assertTrue(look.cause!!.startsWith("D:"))
    }

    @Test fun lowBatteryOnlyWhenUnplugged() {
        assertEquals(emptyList<Concern>(), concerns(calm.copy(battery = 9, plugged = true)))
        assertEquals(listOf(Concern.BATTERY_LOW), concerns(calm.copy(battery = 9, plugged = false)))
    }

    @Test fun gpuThermalThrottlingButNotAPowerCap() {
        val gpu = Stats.Gpu("RTX", 99.0, 4000, 8000, 78, throttle = listOf("power"))
        assertEquals(emptyList<Concern>(), concerns(calm.copy(gpu = gpu)))
        val look = Attention.of(calm.copy(gpu = gpu.copy(throttle = listOf("thermal"))), quiet).single()
        assertEquals(Concern.GPU_THROTTLED, look.concern)
        assertEquals("thermal", look.cause)
    }

    @Test fun hotGpu() = assertEquals(listOf(Concern.GPU_HOT), concerns(calm.copy(gpu = Stats.Gpu("RTX", 50.0, 1, 2, 86))))

    @Test fun batteryComesFirst() {
        val s = calm.copy(cpuTempC = 95.0, ram = 95.0, battery = 5, plugged = false)
        assertEquals(listOf(Concern.BATTERY_LOW, Concern.HOT, Concern.RAM_FULL), concerns(s))
    }
}

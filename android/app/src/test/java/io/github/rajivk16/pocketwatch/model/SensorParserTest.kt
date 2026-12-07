package io.github.rajivk16.pocketwatch.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class SensorParserTest {
    /** The 4.1 additions as this laptop's agent sends them (values seen on the real machine). */
    private val v41 = """{"host":"LAPTOP","cpu":12,"ram":40,"cpu_mhz":2986,"cpu_mhz_max":2400,"cpu_cores_physical":4,
        |"threads":2450,"handles":96000,"battery":80,"plugged":true,
        |"gpu":{"name":"NVIDIA GeForce GTX 1660 Ti","util":3,"mem_used_mb":500,"mem_total_mb":6144,"temp_c":71,
        |"power_w":11.4,"power_limit_w":null,"clock_mhz":300,"clock_max_mhz":2100,"throttle":["idle"],"pstate":"P8"},
        |"wifi":{"ssid":"Home Net","signal_pct":93,"rx_mbps":144.4,"tx_mbps":144.4,"radio":"802.11n","band":"2.4 GHz"},
        |"battery_detail":{"health_pct":75.3,"full_mwh":44213,"design_mwh":58751,"rate_w":0.0,"volts":16.35},
        |"disks":[{"mount":"C:","used_pct":81.4,"free_gb":44.1,"total_gb":237.4},{"mount":"D:","used_pct":35.4,"free_gb":300,"total_gb":465.8}],
        |"sensors":{"cpu_temp_c":64.5,"cpu_package_w":12.25,"fan_rpm":[2100],"disk_temp_c":[38],"mobo_temp_c":null,"age_s":1,
        |"source":"hwinfo","list":[{"label":"GPU Hot Spot","value":71.0,"unit":"°C"}]},
        |"cpu_temp_c":64.5,"sensor_helper":"none","hwinfo":"running"}""".trimMargin()

    private fun parse(body: String) = requireNotNull(StatsParser.parse(body, 1, 1))

    @Test fun parsesEveryAddition() {
        val s = parse(v41)
        assertEquals(2400, s.cpuMhzMax)
        assertEquals(4, s.coresPhysical)
        assertEquals(2450, s.threads)
        assertEquals(96_000, s.handles)
        val g = requireNotNull(s.gpu)
        assertEquals(11.4, requireNotNull(g.powerW), 0.0)
        assertNull(g.powerLimitW)
        assertEquals(300, g.clockMhz)
        assertEquals(2100, g.clockMaxMhz)
        assertEquals(listOf("idle"), g.throttle)
        assertEquals("P8", g.pstate)
        assertEquals(Stats.Wifi("Home Net", 93, 144.4, 144.4, "802.11n", "2.4 GHz"), s.wifi)
        assertEquals(Stats.BatteryDetail(75.3, 44213, 58751, 0.0, 16.35), s.batteryDetail)
        assertEquals(listOf("C:", "D:"), s.drives.map { it.mount })
        assertEquals(44.1, s.drives[0].freeGb, 0.0)
        val sensors = requireNotNull(s.sensors)
        assertEquals(Stats.SensorSource.HWINFO, sensors.source)
        assertEquals(listOf(2100), sensors.fanRpm)
        assertEquals(listOf(Stats.Reading("GPU Hot Spot", 71.0, "°C")), sensors.list)
        assertEquals(64.5, requireNotNull(s.cpuTempC), 0.0)
        assertEquals(Stats.SensorHelper.NONE, s.sensorHelper)
        assertEquals(Stats.Hwinfo.RUNNING, s.hwinfo)
    }

    @Test fun anOlderAgentLeavesEveryAdditionAbsent() {
        val s = parse("""{"cpu":1,"gpu":{"name":"G","util":1,"mem_used_mb":1,"mem_total_mb":2,"temp_c":50}}""")
        assertNull(s.cpuMhzMax); assertNull(s.cpuTempC); assertNull(s.wifi); assertNull(s.batteryDetail)
        assertNull(s.sensors); assertNull(s.sensorHelper); assertNull(s.hwinfo); assertNull(s.threads)
        assertTrue(s.drives.isEmpty())
        val g = requireNotNull(s.gpu)
        assertNull(g.powerW); assertNull(g.pstate); assertTrue(g.throttle.isEmpty())
    }

    @Test fun cpuTemperatureFallsBackToTheSensorsObject() {
        assertEquals(70.0, requireNotNull(parse("""{"sensors":{"cpu_temp_c":70}}""").cpuTempC), 0.0)
        assertNull(parse("""{"cpu_temp_c":"hot"}""").cpuTempC)
    }

    @Test fun hostileValuesAreDroppedOrClamped() {
        val s = parse(
            """{"cpu_mhz_max":-5,"cpu_temp_c":900,"handles":1e30,
            |"gpu":{"name":"G","power_w":1e9,"power_limit_w":0,"clock_mhz":-1,"throttle":["thermal","THERMAL","evil",1,null,"power"],"pstate":"P8; rm"},
            |"wifi":{"ssid":"\u0007Home\nNet","signal_pct":300,"rx_mbps":-4,"radio":"${"x".repeat(80)}"},
            |"battery_detail":{"health_pct":400,"rate_w":-9999,"volts":-1,"full_mwh":"many"},
            |"disks":[{"mount":"C:","used_pct":50,"total_gb":0},{"mount":"","used_pct":1,"total_gb":5},{"mount":"E:","used_pct":"x","total_gb":5},
            |{"mount":"F:","used_pct":20,"free_gb":999,"total_gb":10}],
            |"sensors":{"cpu_temp_c":true,"fan_rpm":[1,2,3,4,5,-1,1e9],"disk_temp_c":[500,40],"list":[{"label":"","value":1},{"label":"X","value":"1"}]},
            |"sensor_helper":"sure","hwinfo":7}""".trimMargin(),
        )
        assertNull(s.cpuMhzMax)
        assertNull(s.cpuTempC)
        assertEquals(100_000_000, s.handles)
        val g = requireNotNull(s.gpu)
        assertEquals(1000.0, requireNotNull(g.powerW), 0.0)
        assertNull(g.powerLimitW)
        assertEquals(0, g.clockMhz)
        assertEquals(listOf("thermal", "power"), g.throttle)
        assertNull(g.pstate)
        val w = requireNotNull(s.wifi)
        assertEquals("HomeNet", w.ssid)
        assertEquals(100, w.signalPct)
        assertEquals(0.0, requireNotNull(w.rxMbps), 0.0)
        assertTrue(requireNotNull(w.radio).length <= 16)
        val b = requireNotNull(s.batteryDetail)
        assertEquals(150.0, requireNotNull(b.healthPct), 0.0)
        assertEquals(-500.0, requireNotNull(b.rateW), 0.0)
        assertNull(b.volts); assertNull(b.fullMwh)
        assertEquals(listOf(Stats.Drive("F:", 20.0, 10.0, 10.0)), s.drives)
        val sensors = requireNotNull(s.sensors)
        assertNull(sensors.cpuTempC)
        assertEquals(listOf(1, 2, 3, 4), sensors.fanRpm)
        assertEquals(listOf(40), sensors.diskTempC)
        assertTrue(sensors.list.isEmpty())
        assertNull(s.sensorHelper); assertNull(s.hwinfo)
    }

    @Test fun listsAreCapped() {
        val disks = (1..20).joinToString(",", "[", "]") { """{"mount":"D$it:","used_pct":1,"free_gb":1,"total_gb":2}""" }
        val list = (1..40).joinToString(",", "[", "]") { """{"label":"${"L".repeat(90)}","value":$it,"unit":"°Cxxxxxxxxxx"}""" }
        val s = parse("""{"disks":$disks,"sensors":{"list":$list}}""")
        assertEquals(SensorParser.MAX_DRIVES, s.drives.size)
        val readings = requireNotNull(s.sensors).list
        assertEquals(SensorParser.MAX_SENSOR_LIST, readings.size)
        assertTrue(readings.all { it.label.length <= SensorParser.MAX_LABEL && it.unit.length <= 8 })
    }

    @Test fun wifiNeedsAnSsidAndASignal() {
        assertNull(parse("""{"wifi":{"ssid":"","signal_pct":50}}""").wifi)
        assertNull(parse("""{"wifi":{"ssid":"Home"}}""").wifi)
        assertNull(parse("""{"wifi":[]}""").wifi)
        assertNull(parse("""{"battery_detail":{}}""").batteryDetail)
        assertNull(parse("""{"sensors":{"age_s":3}}""").sensors)
    }

    @Test fun fuzzedSensorBodiesNeverThrow() {
        val rnd = Random(41)
        val alphabet = "{}[]\":,0123456789.-eEtrufalsn \\"
        repeat(3_000) {
            val chars = StringBuilder(v41)
            repeat(1 + rnd.nextInt(8)) {
                val at = rnd.nextInt(chars.length)
                if (rnd.nextBoolean()) chars.setCharAt(at, alphabet[rnd.nextInt(alphabet.length)]) else chars.deleteCharAt(at)
            }
            val s = StatsParser.parse(chars.toString(), 0, 0) ?: return@repeat
            assertTrue(s.drives.size <= SensorParser.MAX_DRIVES)
            assertTrue(s.wifi == null || requireNotNull(s.wifi).signalPct in 0..100)
            assertTrue(s.cpuTempC == null || requireNotNull(s.cpuTempC) in -20.0..150.0)
            assertTrue(s.gpu?.throttle.orEmpty().all { it in SensorParser.THROTTLE_WORDS })
        }
    }

    @Test fun sensorSourcesOfEveryOs() {
        for ((word, source) in listOf("hwinfo" to Stats.SensorSource.HWINFO, "kernel" to Stats.SensorSource.KERNEL,
            "macos" to Stats.SensorSource.MACOS, "file" to Stats.SensorSource.FILE, "other" to Stats.SensorSource.FILE)) {
            val s = parse("""{"cpu":1,"ram":1,"sensors":{"cpu_temp_c":50,"source":"$word"}}""")
            assertEquals(word, source, s.sensors?.source)
        }
    }
}

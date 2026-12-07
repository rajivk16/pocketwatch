package io.github.rajivk16.pocketwatch.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class StatsParserTest {
    /** A body exactly as the v2.1 agent sends it. */
    private val v21 = """{"host":"LAPTOP-EXAMPLE","cpu":12.5,"ram":61.2,"ram_used_gb":9.8,"ram_total_gb":15.9,
        |"disk":71.0,"battery":88,"plugged":true,"uptime_s":93784,"ts":1764000000.5,"claude_total":3,
        |"claude_active":1,"top_proc":"chrome.exe"}""".trimMargin()

    /** A full v3 (protocol v2) body. */
    private val v3 = v21.dropLast(1) + ""","cores":[10.0,20.5,99.9,0],"cpu_mhz":3100,"swap":4.5,
        |"disk_read_mbps":12.5,"disk_write_mbps":3.25,"net_down_kbps":9600,"net_up_kbps":320.5,"procs":312,
        |"battery_secs":7200,"os":"Windows 11",
        |"top":[{"name":"chrome.exe","cpu":34.5,"mem_mb":1200},{"name":"python.exe","cpu":10,"mem_mb":300}],
        |"top_mem":[{"name":"Code.exe","cpu":2,"mem_mb":2048}],
        |"gpu":{"name":"RTX 4060","util":55.5,"mem_used_mb":2100,"mem_total_mb":8188,"temp_c":61},
        |"claude":[{"project":"pocketwatch","working":true,"idle_s":3},{"project":"site","working":false,"idle_s":600}]}""".trimMargin()

    private fun parse(body: String) = StatsParser.parse(body, latencyMs = 42, nowMs = 1_000)

    @Test fun parsesAV21BodyWithoutTheNewFields() {
        val s = requireNotNull(parse(v21))
        assertEquals("LAPTOP-EXAMPLE", s.host)
        assertEquals(12.5, s.cpu, 0.0)
        assertEquals(61.2, s.ram, 0.0)
        assertEquals(71.0, requireNotNull(s.disk), 0.0)
        assertEquals(88, s.battery)
        assertEquals(true, s.plugged)
        assertEquals(93_784L, s.uptimeS)
        assertEquals(3, s.claudeTotal)
        assertEquals(1, s.claudeActive)
        assertEquals("chrome.exe", s.topProc)
        assertEquals(42L, s.latencyMs)
        assertEquals(1_000L, s.seenAtMs)
        // every v2 field reads as absent
        assertTrue(s.cores.isEmpty() && s.top.isEmpty() && s.topMem.isEmpty() && s.claude.isEmpty())
        assertNull(s.gpu); assertNull(s.netDownKbps); assertNull(s.cpuMhz); assertNull(s.os); assertNull(s.batterySecs)
    }

    @Test fun parsesAFullV3Body() {
        val s = requireNotNull(parse(v3))
        assertEquals(listOf(10.0, 20.5, 99.9, 0.0), s.cores)
        assertEquals(3100, s.cpuMhz)
        assertEquals(4.5, requireNotNull(s.swap), 0.0)
        assertEquals(12.5, requireNotNull(s.diskReadMbps), 0.0)
        assertEquals(3.25, requireNotNull(s.diskWriteMbps), 0.0)
        assertEquals(9600.0, requireNotNull(s.netDownKbps), 0.0)
        assertEquals(320.5, requireNotNull(s.netUpKbps), 0.0)
        assertEquals(312, s.procs)
        assertEquals(7200L, s.batterySecs)
        assertEquals("Windows 11", s.os)
        assertEquals(Stats.Proc("chrome.exe", 34.5, 1200), s.top[0])
        assertEquals(2, s.top.size)
        assertEquals(Stats.Proc("Code.exe", 2.0, 2048), s.topMem.single())
        assertEquals(Stats.Gpu("RTX 4060", 55.5, 2100, 8188, 61), s.gpu)
        assertEquals(Stats.ClaudeSession("pocketwatch", true, 3), s.claude[0])
        assertEquals(Stats.ClaudeSession("site", false, 600), s.claude[1])
    }

    @Test fun nullsForOptionalFieldsReadAsAbsent() {
        val s = requireNotNull(parse("""{"cpu":1,"disk":null,"battery":null,"plugged":null,"gpu":null,"cpu_mhz":null,"battery_secs":null}"""))
        assertNull(s.disk); assertNull(s.battery); assertNull(s.plugged); assertNull(s.gpu); assertNull(s.cpuMhz)
        assertEquals(StatsParser.DEFAULT_HOST, s.host)
    }

    @Test fun clampsOutOfRangeNumbers() {
        val s = requireNotNull(parse("""{"cpu":250,"ram":-4,"battery":180,"uptime_s":-1,"claude_total":1e9,
            |"cores":[-5,500],"net_down_kbps":-1,"net_up_kbps":1e300,"gpu":{"util":900,"temp_c":9999,"mem_used_mb":-1}}""".trimMargin()))
        assertEquals(100.0, s.cpu, 0.0)
        assertEquals(0.0, s.ram, 0.0)
        assertEquals(100, s.battery)
        assertEquals(0L, s.uptimeS)
        assertEquals(999, s.claudeTotal)
        assertEquals(listOf(0.0, 100.0), s.cores)
        assertEquals(0.0, requireNotNull(s.netDownKbps), 0.0)
        assertTrue(requireNotNull(s.netUpKbps) <= 1e8)
        val gpu = requireNotNull(s.gpu)
        assertEquals(100.0, gpu.util, 0.0)
        assertEquals(150, gpu.tempC)
        assertEquals(0, gpu.memUsedMb)
    }

    @Test fun capsListsAndStrings() {
        val cores = (1..200).joinToString(",", "[", "]")
        val procs = (1..10).joinToString(",", "[", "]") { """{"name":"${"p".repeat(100)}$it","cpu":1,"mem_mb":1}""" }
        val sessions = (1..20).joinToString(",", "[", "]") { """{"project":"${"x".repeat(80)}","working":true,"idle_s":1}""" }
        val s = requireNotNull(parse("""{"host":"${"h".repeat(500)}","cores":$cores,"top":$procs,"top_mem":$procs,"claude":$sessions}"""))
        assertEquals(StatsParser.MAX_HOST, s.host.length)
        assertEquals(StatsParser.MAX_CORES, s.cores.size)
        assertEquals(StatsParser.MAX_TOP, s.top.size)
        assertEquals(StatsParser.MAX_TOP, s.topMem.size)
        assertTrue(s.top.all { it.name.length <= StatsParser.MAX_PROC_NAME })
        assertEquals(StatsParser.MAX_CLAUDE, s.claude.size)
        assertTrue(s.claude.all { it.project.length <= StatsParser.MAX_PROJECT })
    }

    @Test fun toleratesWrongTypes() {
        val s = requireNotNull(parse("""{"host":7,"cpu":"high","battery":"88","plugged":"yes","cores":"many",
            |"top":{"name":"x"},"gpu":[1,2],"claude":[1,"a",null,{"working":true}],"os":42}""".trimMargin()))
        assertEquals(StatsParser.DEFAULT_HOST, s.host)
        assertEquals(0.0, s.cpu, 0.0)
        assertNull(s.battery); assertNull(s.plugged); assertNull(s.gpu); assertNull(s.os)
        assertTrue(s.cores.isEmpty() && s.top.isEmpty() && s.claude.isEmpty())
    }

    @Test fun stripsControlCharactersFromNames() {
        val s = requireNotNull(parse("""{"host":"LAP\u0007TOP\n","top_proc":"\u001b[31mevil"}"""))
        assertEquals("LAPTOP", s.host)
        assertEquals("[31mevil", s.topProc)
    }

    @Test fun nonObjectsGiveNull() {
        for (body in listOf("", "[]", "null", "42", "\"x\"", "{", "<html>"))
            assertNull(body, parse(body))
    }

    @Test fun fuzzedBodiesNeverThrowAndStayBounded() {
        val rnd = Random(20261126)
        val alphabet = "{}[]\":,0123456789.-+eEtrufalsn \\u\u0000\u00e9abc"
        val seeds = listOf(v21, v3)
        repeat(4_000) { round ->
            val body = when (round % 3) {
                0 -> String(CharArray(rnd.nextInt(200)) { alphabet[rnd.nextInt(alphabet.length)] })
                1 -> mutate(seeds[rnd.nextInt(2)], rnd, alphabet)
                else -> seeds[rnd.nextInt(2)].let { it.substring(0, rnd.nextInt(it.length + 1)) }
            }
            val s = StatsParser.parse(body, latencyMs = -5, nowMs = 0) ?: return@repeat
            assertBounded(s)
        }
    }

    private fun mutate(seed: String, rnd: Random, alphabet: String): String {
        val chars = StringBuilder(seed)
        repeat(1 + rnd.nextInt(6)) {
            val at = rnd.nextInt(chars.length)
            when (rnd.nextInt(3)) {
                0 -> chars.setCharAt(at, alphabet[rnd.nextInt(alphabet.length)])
                1 -> chars.deleteCharAt(at)
                else -> chars.insert(at, alphabet[rnd.nextInt(alphabet.length)])
            }
        }
        return chars.toString()
    }

    private fun assertBounded(s: Stats) {
        assertTrue(s.cpu in 0.0..100.0 && s.ram in 0.0..100.0)
        assertTrue(s.disk == null || requireNotNull(s.disk) in 0.0..100.0)
        assertTrue(s.battery == null || requireNotNull(s.battery) in 0..100)
        assertTrue(s.host.length <= StatsParser.MAX_HOST && s.host.isNotEmpty())
        assertTrue(s.topProc.length <= StatsParser.MAX_TOP_PROC)
        assertTrue(s.cores.size <= StatsParser.MAX_CORES && s.cores.all { it in 0.0..100.0 })
        assertTrue(s.top.size <= StatsParser.MAX_TOP && s.claude.size <= StatsParser.MAX_CLAUDE)
        assertTrue(s.uptimeS >= 0 && s.latencyMs >= 0 && s.claudeTotal in 0..999)
    }
}

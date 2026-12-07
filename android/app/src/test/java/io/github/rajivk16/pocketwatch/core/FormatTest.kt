package io.github.rajivk16.pocketwatch.core

import org.junit.Assert.assertEquals
import org.junit.Test

class FormatTest {
    @Test fun bytes() {
        val table = listOf(
            0.0 to "0 B", 512.0 to "512 B", 1_023.0 to "1023 B", 1_024.0 to "1.0 KB", 1_536.0 to "1.5 KB",
            10_138.0 to "9.9 KB", 10_240.0 to "10 KB", 12_345.0 to "12 KB",
            // rounding carries into the next unit instead of printing "1024 KB"
            1_048_000.0 to "1023 KB", 1_048_100.0 to "1.0 MB",
            1_258_292.0 to "1.2 MB", 3_650_722_202.0 to "3.4 GB", 1_209_462_790_554.0 to "1.1 TB", 5e18 to "4441 PB",
            -5.0 to "0 B", Double.NaN to "0 B", Double.POSITIVE_INFINITY to "0 B",
        )
        for ((input, expected) in table) assertEquals("$input", expected, Format.bytes(input))
    }

    @Test fun rates() {
        assertEquals("1.2 MB/s", Format.rate(1_258_292.0))
        // 10067 kilobits per second (SI) is 1.258 million bytes per second, 1.2 MiB/s.
        assertEquals("1.2 MB/s", Format.rateFromKbps(10_067.0))
        assertEquals("125 B/s", Format.rateFromKbps(1.0))
        assertEquals("0 B/s", Format.rateFromKbps(0.0))
        assertEquals("45 MB/s", Format.rateFromMBps(45.0))
    }

    @Test fun megabytesAndPercent() {
        assertEquals("512 MB", Format.megabytes(512.0))
        assertEquals("16 GB", Format.megabytes(16_384.0))
        assertEquals("42%", Format.percent(41.6))
        assertEquals("100%", Format.percent(140.0))
        assertEquals("0%", Format.percent(Double.NaN))
    }

    @Test fun durations() {
        val table = listOf(
            -3L to "0s", 0L to "0s", 45L to "45s", 60L to "1m", 725L to "12m 5s", 3_600L to "1h",
            18_720L to "5h 12m", 86_400L to "1d", 190_800L to "2d 5h", 259_200L to "3d",
        )
        for ((input, expected) in table) assertEquals("$input", expected, Format.duration(input))
    }

    @Test fun ages() {
        val table = listOf(
            -1L to "now", 0L to "now", 9_999L to "now", 12_000L to "12 s", 59_999L to "59 s", 60_000L to "1 min",
            240_000L to "4 min", 3_600_000L to "1 h", 10_800_000L to "3 h", 172_800_000L to "2 d",
        )
        for ((input, expected) in table) assertEquals("$input", expected, Format.age(input))
    }
}

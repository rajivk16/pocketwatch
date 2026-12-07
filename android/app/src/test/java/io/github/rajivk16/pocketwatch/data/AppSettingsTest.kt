package io.github.rajivk16.pocketwatch.data

import io.github.rajivk16.pocketwatch.widget.options.KeyValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class MemoryKeyValue : KeyValue {
    val map = mutableMapOf<String, String>()
    override fun get(key: String): String? = map[key]
    override fun put(entries: Map<String, String?>) {
        entries.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
    }
}

class AppSettingsTest {
    @Test fun defaults() {
        val s = AppSettings(MemoryKeyValue())
        assertTrue(s.haptics)
        assertTrue(s.alert(AlertKind.CLAUDE_FINISHED))
        assertTrue(s.alert(AlertKind.RUNNING_HOT))
        assertTrue(s.alert(AlertKind.BATTERY_LOW))
        assertFalse(s.alert(AlertKind.OFFLINE)) // a laptop going to sleep is normal: opt in
    }

    @Test fun changesPersist() {
        val kv = MemoryKeyValue()
        AppSettings(kv).apply {
            haptics = false
            setAlert(AlertKind.OFFLINE, true)
        }
        val again = AppSettings(kv)
        assertFalse(again.haptics)
        assertTrue(again.alert(AlertKind.OFFLINE))
        assertEquals("false", kv.map["haptics"])
    }

    @Test fun theNotificationQuestionIsRememberedOnceAsked() {
        val kv = MemoryKeyValue()
        assertEquals(false, AppSettings(kv).notificationsAsked)
        AppSettings(kv).notificationsAsked = true
        assertEquals(true, AppSettings(kv).notificationsAsked) // a fresh instance reads it back
    }

    @Test fun garbageReadsAsTheDefault() {
        val kv = MemoryKeyValue().apply { map["haptics"] = "maybe"; map["alert.running_hot"] = "" }
        val s = AppSettings(kv)
        assertTrue(s.haptics)
        assertTrue(s.alert(AlertKind.RUNNING_HOT))
    }
}

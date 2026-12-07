package io.github.rajivk16.pocketwatch.data

import io.github.rajivk16.pocketwatch.widget.options.KeyValue

/** What an alert is about; each has its own switch (Laptop tab) and notification channel. */
enum class AlertKind(val key: String, val onByDefault: Boolean) {
    CLAUDE_FINISHED("claude_finished", true),
    RUNNING_HOT("running_hot", true),
    BATTERY_LOW("battery_low", true),
    /** Off by default: a laptop that sleeps is normal, and that would buzz every evening. */
    OFFLINE("offline", false),
}

/** App-wide switches (not per widget): haptics and the alerts. Anything unreadable is the default. */
class AppSettings(private val store: KeyValue) {
    var haptics: Boolean
        get() = bool(K_HAPTICS, true)
        set(value) = store.put(mapOf(K_HAPTICS to value.toString()))

    /** True once Android has been asked for the notification permission (after that, only Settings can grant it). */
    var notificationsAsked: Boolean
        get() = bool(K_ASKED, false)
        set(value) = store.put(mapOf(K_ASKED to value.toString()))

    fun alert(kind: AlertKind): Boolean = bool(ALERT + kind.key, kind.onByDefault)

    fun setAlert(kind: AlertKind, on: Boolean) = store.put(mapOf(ALERT + kind.key to on.toString()))

    private fun bool(key: String, default: Boolean): Boolean = when (store.get(key)) {
        "true" -> true
        "false" -> false
        else -> default
    }

    companion object {
        const val FILE = "app_settings"
        private const val K_HAPTICS = "haptics"
        private const val K_ASKED = "notifications_asked"
        private const val ALERT = "alert."
    }
}

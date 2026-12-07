package io.github.rajivk16.pocketwatch.widget.options

import android.content.Context

/** [KeyValue] over a private SharedPreferences file. */
class PrefsKeyValue(context: Context, file: String) : KeyValue {
    private val sp = context.applicationContext.getSharedPreferences(file, Context.MODE_PRIVATE)

    override fun get(key: String): String? = sp.getString(key, null)

    override fun put(entries: Map<String, String?>) {
        val e = sp.edit()
        for ((k, v) in entries) if (v == null) e.remove(k) else e.putString(k, v)
        e.apply()
    }
}

package io.github.rajivk16.pocketwatch.widget.options

import io.github.rajivk16.pocketwatch.widget.layout.Kind

/** A tiny string store (SharedPreferences in the app, a map in tests). */
interface KeyValue {
    /** The value at [key], or null. */
    fun get(key: String): String?

    /** Writes every entry at once; a null value removes the key. */
    fun put(entries: Map<String, String?>)
}

/** Per-widget [WidgetOptions], keyed by the launcher's widget id, plus the defaults each kind starts from. */
class OptionStore(private val store: KeyValue) {

    /** The options of widget [id] (defaults for anything not chosen). */
    fun get(id: Int): WidgetOptions = read(id.toString())

    /** Stores [options] for widget [id]. */
    fun save(id: Int, options: WidgetOptions) = write(id.toString(), options)

    /** True when widget [id] has options of its own (it went through Widget setup). */
    fun has(id: Int): Boolean = store.get(key(id, MARK)) != null

    /** The options a newly placed widget of [kind] starts with (chosen in the app's gallery). */
    fun defaults(kind: Kind): WidgetOptions = read(kindKey(kind))

    /** Stores the options newly placed widgets of [kind] start with. */
    fun saveDefaults(kind: Kind, options: WidgetOptions) = write(kindKey(kind), options)

    /** Widget [id]'s own options, or [kind]'s defaults when it has none yet (Widget setup's starting point). */
    fun forWidget(id: Int, kind: Kind): WidgetOptions = if (has(id)) get(id) else defaults(kind)

    private fun write(owner: String, options: WidgetOptions) {
        val entries = HashMap<String, String?>()
        entries["$owner.$MARK"] = VERSION
        for (k in OptionKey.entries) entries["$owner.${k.stored}"] = k.get(options).name
        store.put(entries)
    }

    private fun read(owner: String): WidgetOptions =
        OptionKey.entries.fold(WidgetOptions()) { o, k -> k.parse(store.get("$owner.${k.stored}"))?.let { k.set(o, it) } ?: o }

    private fun kindKey(kind: Kind) = "$KIND_PREFIX${kind.name}"

    /** Forgets removed widgets. */
    fun forget(ids: IntArray) {
        val gone = HashMap<String, String?>()
        for (id in ids) {
            gone[key(id, MARK)] = null
            for (k in OptionKey.entries) gone[key(id, k.stored)] = null
        }
        store.put(gone)
    }

    private fun key(id: Int, name: String) = "$id.$name"

    companion object {
        /** Name of the SharedPreferences file holding the options. */
        const val FILE = "widget_options"

        private const val MARK = "v"
        private const val KIND_PREFIX = "kind."
        private const val VERSION = "6"
    }
}

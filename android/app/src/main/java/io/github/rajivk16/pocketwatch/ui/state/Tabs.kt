package io.github.rajivk16.pocketwatch.ui.state

/** The four screens of the app, in tab-bar order. */
enum class Tab { LIVE, WIDGETS, ACTIONS, LAPTOP }

/**
 * Which tab is showing and which showed before, so the switch can slide the right way and back can return
 * to Live. Immutable; every change returns a new state.
 */
data class TabState(val current: Tab = Tab.LIVE, val previous: Tab? = null) {

    /** The state after choosing [tab]; choosing the current tab changes nothing. */
    fun select(tab: Tab): TabState = if (tab == current) this else TabState(tab, current)

    /** -1 when the new tab sits left of the old one, +1 when right, 0 on first show or no change. */
    val direction: Int get() = previous?.let { Integer.signum(current.ordinal - it.ordinal) } ?: 0

    /** Back from any tab but Live goes to Live; on Live, back leaves the app (null). */
    fun back(): TabState? = if (current == Tab.LIVE) null else select(Tab.LIVE)

    companion object {
        /** The tab stored as [name] (saved state, a launcher shortcut), else Live. */
        fun restore(name: String?): TabState = TabState(Tab.entries.firstOrNull { it.name == name } ?: Tab.LIVE)
    }
}

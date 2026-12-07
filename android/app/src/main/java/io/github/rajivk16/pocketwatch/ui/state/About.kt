package io.github.rajivk16.pocketwatch.ui.state

/** What the About section says: the version, where the source lives, and the licences of what the app bundles. */
object About {
    const val SOURCE = "https://github.com/rajivk16/pocketwatch"

    /** A third-party work bundled in the APK, and the licence text shipped with it in `assets/`. */
    data class Licence(val name: String, val licence: String, val file: String)

    val LICENCES = listOf(
        Licence("Google Sans Code", "SIL Open Font License 1.1", "licenses/GoogleSansCode-OFL.txt"),
        Licence("Google Sans Flex", "SIL Open Font License 1.1", "licenses/GoogleSansFlex-OFL.txt"),
        Licence("Material Symbols", "Apache License 2.0", "licenses/MaterialSymbols-Apache-2.0.txt"),
    )

    /** The version as shown; a dash when the package manager has none. */
    fun version(name: String?): String = name?.takeIf { it.isNotBlank() } ?: "–"
}

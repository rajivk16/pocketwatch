package io.github.rajivk16.pocketwatch.ui.state

import org.junit.Assert.assertEquals
import org.junit.Test

class AboutTest {
    @Test fun sourceIsTheProjectRepository() =
        assertEquals("https://github.com/rajivk16/pocketwatch", About.SOURCE)

    @Test fun versionLineNamesTheAppAndItsLicence() {
        assertEquals("1.0.0", About.version("1.0.0"))
        assertEquals("–", About.version(null))
        assertEquals("–", About.version(""))
    }

    @Test fun everyBundledLicenceIsListedWithItsFile() =
        assertEquals(
            listOf("licenses/GoogleSansCode-OFL.txt", "licenses/GoogleSansFlex-OFL.txt", "licenses/MaterialSymbols-Apache-2.0.txt"),
            About.LICENCES.map { it.file },
        )
}

package dev.n2k02.chargewatt

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** One header names the page; the page itself never repeats it. */
class PageHeaderContractTest {
    private val ui = listOf(File("src/main/java/dev/n2k02/chargewatt/MainActivity.kt"),
        File("app/src/main/java/dev/n2k02/chargewatt/MainActivity.kt")).first { it.isFile }.readText()

    @Test fun everySubpageHasItsOwnIconAndTitle() {
        val header = ui.substringAfter("topBar = {").substringBefore("bottomBar = {")
        for (page in listOf("Widget", "Startup", "Details", "Updates")) {
            assertEquals("$page needs an icon and a title", 2, Regex("\"$page\" ->").findAll(header).count())
        }
    }

    @Test fun pagesDoNotRepeatTheirTitle() {
        assertFalse(ui.contains("Widget and battery settings"))
        assertFalse(ui.contains("SectionLabel("))
    }

    @Test fun intervalSliderRoundsInsteadOfTruncating() {
        assertTrue(ui.contains("BatteryMath.refreshSeconds(it.roundToInt())"))
    }
}

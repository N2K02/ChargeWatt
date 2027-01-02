package dev.n2k02.chargewatt

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WidgetPinningTest {
    @Test fun addCardUsesInventoryAndResumeEventsInsteadOfPolls() {
        val root = listOf(File("app/src/main/java/dev/n2k02/chargewatt"), File("src/main/java/dev/n2k02/chargewatt")).first { it.isDirectory }
        val card = File(root, "BatteryDashboard.kt").readText().substringAfter("private fun AddWidgetCard()").substringBefore("@Composable")
        assertTrue(card.contains("WidgetUpdater.inventoryRevision"))
        assertTrue(card.contains("screenGate.changes"))
        assertFalse(card.contains("while (offer)"))
        assertFalse(card.contains("delay(1_000"))
    }

    @Test fun offersTheWidgetOnlyWhenNoneIsPlacedAndTheLauncherCan() {
        assertTrue(WidgetPinning.shouldOffer(widgets = 0, launcherSupports = true))
        assertFalse(WidgetPinning.shouldOffer(widgets = 1, launcherSupports = true))
        assertFalse(WidgetPinning.shouldOffer(widgets = 0, launcherSupports = false))
    }
}

package dev.n2k02.chargewatt

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetPinningTest {
    @Test fun offersTheWidgetOnlyWhenNoneIsPlacedAndTheLauncherCan() {
        assertTrue(WidgetPinning.shouldOffer(widgets = 0, launcherSupports = true))
        assertFalse(WidgetPinning.shouldOffer(widgets = 1, launcherSupports = true))
        assertFalse(WidgetPinning.shouldOffer(widgets = 0, launcherSupports = false))
    }
}

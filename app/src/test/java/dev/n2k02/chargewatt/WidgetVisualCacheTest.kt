package dev.n2k02.chargewatt

import org.junit.Assert.*
import org.junit.Test

class WidgetVisualCacheTest {
    private val reading = BatteryReading(40,900.0,5.0,4.5,30.0,ChargeMode.CHARGING,PowerSource.AC,"Good",10,0)
    @Test fun unchangedRawSamplesReuseExactVisualIncludingAccessibility() {
        val cache=WidgetVisualCache()
        val first=cache.resolve(reading,"W")
        assertSame(first,cache.resolve(reading.copy(sampledAtMs=1000,timeToFullMs=1234,health="Unknown"),"W"))
        assertEquals("+4.50W", first.primary)
        assertEquals("+900mA", first.secondary)
        assertEquals("AC charging, 30°, 40%, +4.50 W, +900 mA, 5.00 V",first.description)
        assertEquals(first,cache.resolve(reading.copy(temperatureC=30.01,powerW=4.5001),"W"))
        assertNotEquals(first,cache.resolve(reading.copy(temperatureC=30.5),"W"))
        assertNotEquals(first,cache.resolve(reading,"mA"))
        cache.clear()
        assertNotSame(first,cache.resolve(reading,"W"))
    }
    @Test fun actualIconContrastAndAccessibilityChangesCannotBeCoalesced() {
        val cache=WidgetVisualCache()
        val first=cache.resolve(reading,"W")
        val wireless=cache.resolve(reading.copy(source=PowerSource.WIRELESS),"W")
        assertEquals(WidgetChargeIcon.WIRELESS,wireless.icon)
        assertNotEquals(first,wireless)
        val negative=cache.resolve(reading.copy(currentMa=-0.001,powerW=-0.000001),"W")
        assertTrue(negative.draining)
        assertNotEquals(first,negative)
        assertNotEquals(wireless.description,negative.description)
    }
    @Test fun sameContentPreservesDataClassDoubleSemanticsWithoutCopying() {
        val nan=reading.copy(currentMa=Double.NaN)
        assertTrue(nan.sameContent(nan.copy(sampledAtMs=500)))
        assertFalse(reading.copy(currentMa=0.0).sameContent(reading.copy(currentMa=-0.0)))
        assertFalse(reading.sameContent(reading.copy(timeToFullMs=500)))
    }
}

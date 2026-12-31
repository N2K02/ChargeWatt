package dev.n2k02.chargewatt

import org.junit.Assert.*
import org.junit.Test

/** Synthetic native-load test runs against the actual signed release APK, without phone data. */
class NativeAppDeviceTest {
    @Test fun nativeKernelLoadsAndMatchesExpectedOutput() {
        assertTrue("native library must load in minified Android app", NativeApp.AVAILABLE)
        val result = DoubleArray(1)
        assertEquals(2, NativeApp.chargeMinute(15, 10.0, 4.0, 1, result))
        assertEquals(9.625, result[0], 0.0)
        assertEquals(-1, NativeApp.chargeMinute(1, 0.0, Double.NaN, 0, result))
    }
}

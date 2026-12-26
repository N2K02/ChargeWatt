package dev.n2k02.chargewatt

import android.os.BatteryManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChargeEstimateTest {
    private fun reading(mode: ChargeMode, ms: Long?) = BatteryReading(
        level = 50, currentMa = 1000.0, voltageV = 4.0, powerW = 4.0, temperatureC = 30.0,
        mode = mode, source = PowerSource.AC, health = "Good", cycleCount = 1,
        sampledAtMs = 0L, timeToFullMs = ms)

    @Test fun durationRoundsUpToWholeMinutes() {
        assertNull(BatteryMath.duration(null))
        assertNull(BatteryMath.duration(0L))
        assertNull(BatteryMath.duration(-1L))
        assertEquals("1 min", BatteryMath.duration(1L))
        assertEquals("59 min", BatteryMath.duration(59 * 60_000L))
        assertEquals("1 h", BatteryMath.duration(59 * 60_000L + 1L))
        assertEquals("1 h 5 min", BatteryMath.duration(65 * 60_000L))
        assertEquals("2 h", BatteryMath.duration(120 * 60_000L))
    }

    @Test fun estimateIsShownOnlyWhileCharging() {
        assertEquals("Full in 30 min", reading(ChargeMode.CHARGING, 1_800_000L).timeToFullText)
        assertEquals("30 min", reading(ChargeMode.CHARGING, 1_800_000L).timeToFullValue)
        assertNull(reading(ChargeMode.CHARGING, null).timeToFullText)
        assertEquals("Calculating", reading(ChargeMode.CHARGING, null).timeToFullValue)
        assertNull(reading(ChargeMode.DISCHARGING, 1_800_000L).timeToFullText)
        assertEquals("Not charging", reading(ChargeMode.DISCHARGING, 1_800_000L).timeToFullValue)
        assertEquals("Not charging", reading(ChargeMode.IDLE, null).timeToFullValue)
        assertEquals("Full", reading(ChargeMode.FULL, null).timeToFullValue)
    }

    @Test fun androidIsAskedAtMostEveryFifteenSecondsAndNeverWhileDischarging() {
        var calls = 0
        var answer = 60_000L
        val cache = ChargeTimeCache()
        fun at(now: Long, mode: ChargeMode = ChargeMode.CHARGING) = cache.get(mode, now) { calls++; answer }
        assertEquals(60_000L, at(1_000))
        answer = 50_000L
        assertEquals(60_000L, at(15_999))
        assertEquals(1, calls)
        assertEquals(50_000L, at(16_000))
        assertNull(at(16_001, ChargeMode.DISCHARGING))
        assertEquals(2, calls)
        // Plugging in again must not reuse the estimate from the last session.
        answer = -1L
        assertNull(at(16_002))
        assertEquals(3, calls)
    }

    @Test fun everyAndroidHealthValueHasAPlainLabel() {
        assertEquals("Good", BatteryMath.health(BatteryManager.BATTERY_HEALTH_GOOD))
        assertEquals("Overheated", BatteryMath.health(BatteryManager.BATTERY_HEALTH_OVERHEAT))
        assertEquals("Dead", BatteryMath.health(BatteryManager.BATTERY_HEALTH_DEAD))
        assertEquals("Overvoltage", BatteryMath.health(BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE))
        assertEquals("Too cold", BatteryMath.health(BatteryManager.BATTERY_HEALTH_COLD))
        assertEquals("Failure", BatteryMath.health(BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE))
        assertEquals("Unknown", BatteryMath.health(-1))
        assertEquals("Unknown", BatteryMath.health(null))
    }
}

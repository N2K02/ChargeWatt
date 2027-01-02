package dev.n2k02.chargewatt

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class NativeAppParityTest {
    @Test fun minuteModelMatchesOriginalForSyntheticSamples() {
        if (java.lang.Boolean.getBoolean("n2k02.native.required")) assertTrue("native library must load", NativeApp.AVAILABLE)
        assumeTrue(NativeApp.AVAILABLE)
        val rng = java.util.Random(42)
        val result = DoubleArray(1)
        repeat(10000) {
            val n = rng.nextInt(100001)
            val w = rng.nextDouble() * 20.0
            val a = rng.nextDouble() * 20.0 - 5.0
            val previous = rng.nextInt(60)
            val slow = if (n >= 15 && w >= 3.0 && a < w * 0.5) (previous + 1).coerceAtMost(2) else 0
            assertEquals(slow, NativeApp.chargeMinute(n, w, a, previous, result))
            assertEquals(UsualPower(n, w).learn(a).watts, result[0], 0.0)
        }
        assertEquals(-1, NativeApp.chargeMinute(-1, 0.0, 1.0, 0, result))
        assertEquals(-1, NativeApp.chargeMinute(1, 0.0, Double.NaN, 0, result))
        assertEquals(-1, NativeApp.chargeMinute(1, 0.0, 1.0, 0, DoubleArray(0)))
    }
    @Test fun sampleFlagsAndMalformedState() {
        if (java.lang.Boolean.getBoolean("n2k02.native.required")) assertTrue(NativeApp.AVAILABLE)
        assumeTrue(NativeApp.AVAILABLE)
        val state = DoubleArray(2)
        assertEquals(2, NativeApp.chargeSample(60_000,0,4,20.0,5.0,true,state))
        assertArrayEquals(doubleArrayOf(25.0,5.0),state,0.0)
        assertEquals(1, NativeApp.chargeSample(120_000,0,59,295.0,6.0,true,state))
        assertArrayEquals(doubleArrayOf(6.0,1.0),state,0.0)
        assertEquals(-1, NativeApp.chargeSample(0,0,Int.MAX_VALUE,1.0,2.0,true,state))
        assertEquals(-1, NativeApp.chargeSample(0,0,0,0.0,Double.NaN,true,state))
        assertEquals(-1, NativeApp.chargeSample(0,0,0,0.0,5.0,true,DoubleArray(1)))
    }
    @Test fun rawBatterySnapshotNativeFallbackAndExtremeInputs() {
        if (java.lang.Boolean.getBoolean("n2k02.native.required")) assertTrue(NativeApp.AVAILABLE)
        val rng = java.util.Random(42)
        repeat(10000) {
            val level = rng.nextInt(); val scale = rng.nextInt(); val ua = rng.nextInt(40_000_003)-20_000_001
            val mv = rng.nextInt(12000)-1000; val temp = if (it%10==0) Int.MIN_VALUE else rng.nextInt(1000)-100
            val cycles = rng.nextInt(10000)-100; val status = rng.nextInt(8); val plugged = rng.nextInt(16)
            assertEquals(BatterySnapshotNormalizer.normalize(level,scale,ua,mv,temp,cycles,status,plugged,false),
                BatterySnapshotNormalizer.normalize(level,scale,ua,mv,temp,cycles,status,plugged))
        }
        assertEquals(100, BatterySnapshotNormalizer.normalize(Int.MAX_VALUE,1,Int.MIN_VALUE,0,Int.MIN_VALUE,-1,3,0).level)
        assumeTrue(NativeApp.AVAILABLE)
        assertEquals(-1, NativeApp.normalizeBattery(40,100,900000,5000,435,10,2,1,DoubleArray(5)))
    }
}

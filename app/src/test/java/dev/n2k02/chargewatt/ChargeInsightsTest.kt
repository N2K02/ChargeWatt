package dev.n2k02.chargewatt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChargeInsightsTest {
    private fun reading(watts: Double?, level: Int = 30, source: PowerSource = PowerSource.AC,
                        mode: ChargeMode = ChargeMode.CHARGING, temp: Double = 30.0) = BatteryReading(
        level = level, currentMa = watts?.times(250), voltageV = 4.0, powerW = watts, temperatureC = temp,
        mode = mode, source = source, health = "Good", cycleCount = 1, sampledAtMs = 0L)

    private class Bench {
        val stored = mutableMapOf<String, String>()
        var writes = 0
        var now = 0L
        var learner = ChargeLearner({ stored[it] }, { k, v -> stored[k] = v; writes++ })
        fun minutes(count: Int, reading: BatteryReading): String? {
            var last: String? = null
            repeat(count * 60) { now += 1_000; last = learner.observe(reading, now) }
            return last
        }
    }

    @Test fun warnsOnlyWhenPowerStaysFarBelowTheLearnedNormal() {
        val bench = Bench()
        assertNull("Nothing learned yet", bench.minutes(5, reading(3.5)))
        bench.stored.clear()
        assertNull(bench.minutes(30, reading(14.0)))
        assertNull("One slow minute is noise", bench.minutes(1, reading(5.0)))
        val text = bench.minutes(3, reading(5.0))
        assertNotNull(text)
        assertTrue(text!!, text.contains("5.0 W now"))
        assertNull("Recovered", bench.minutes(2, reading(14.0)))
    }

    @Test fun chargerTypesAndBatteryRangesAreComparedSeparately() {
        val bench = Bench()
        bench.minutes(30, reading(20.0))
        assertNull(bench.minutes(5, reading(5.0, source = PowerSource.USB)))
        assertNull(bench.minutes(5, reading(5.0, level = 90)))
        assertNotNull(bench.minutes(5, reading(5.0)))
        assertNull(ChargeLearner.bucketOf(reading(5.0, mode = ChargeMode.DISCHARGING)))
        assertNull(ChargeLearner.bucketOf(reading(5.0, mode = ChargeMode.FULL)))
        assertNull(ChargeLearner.bucketOf(reading(5.0, source = PowerSource.UNKNOWN)))
    }

    @Test fun learnsAcrossRestartsWithAtMostOneWriteAMinute() {
        val bench = Bench()
        bench.minutes(20, reading(14.0))
        assertTrue(bench.writes in 1..20)
        bench.learner = ChargeLearner({ bench.stored[it] }, { k, v -> bench.stored[k] = v })
        assertNotNull(bench.minutes(4, reading(4.0)))
    }

    @Test fun unpluggingClearsTheWarning() {
        val bench = Bench()
        bench.minutes(30, reading(14.0))
        assertNotNull(bench.minutes(4, reading(4.0)))
        assertNull(bench.learner.observe(reading(-2.0, mode = ChargeMode.DISCHARGING), bench.now + 1_000))
    }

    @Test fun usualPowerSurvivesStorageAndBrokenTextStartsOver() {
        val usual = UsualPower().learn(10.0).learn(12.0)
        assertEquals(usual, UsualPower.decode(usual.encode()))
        assertEquals(11.0, usual.watts, 0.001)
        for (bad in listOf(null, "", "x", "3", "3;NaN", "0;4", "-1;4", "3;-2")) assertEquals(UsualPower(), UsualPower.decode(bad))
    }

    @Test fun heatIsExplainedFirst() {
        assertNull(insightFor(null, "slow"))
        assertEquals("slow", insightFor(reading(5.0), "slow"))
        assertTrue(insightFor(reading(5.0, temp = 43.0), "slow")!!.contains("warm"))
        assertTrue(insightFor(reading(-5.0, mode = ChargeMode.DISCHARGING, temp = 43.0), null)!!.contains("heavy apps"))
        assertNull(insightFor(reading(5.0), null))
    }

    @Test fun steadyReadingsSlowTheRefreshAndAnyChangeRestoresIt() {
        val pace = RefreshPace()
        val same = reading(10.0)
        assertEquals(listOf(1, 2, 4, 5, 5), List(5) { pace.next(1, true, false, same) })
        assertEquals(1, pace.next(1, true, false, reading(12.0)))
        assertEquals(2, pace.next(1, true, false, reading(12.1)))
        assertEquals(1, pace.next(1, true, false, reading(12.1, source = PowerSource.USB)))
    }

    @Test fun savedIntervalIsTheFastestPaceAndManualModeKeepsIt() {
        val pace = RefreshPace()
        val same = reading(10.0)
        assertEquals(listOf(8, 8, 8), List(3) { pace.next(8, true, false, same) })
        assertEquals(listOf(1, 1, 1), List(3) { pace.next(1, false, true, same) })
        assertEquals(10, pace.next(1, true, true, same))
        assertEquals(10, pace.next(10, true, true, same))
    }

    @Test fun timeLeftIsShownOnlyOnBattery() {
        assertEquals("About 2 h left", reading(-2.0, mode = ChargeMode.DISCHARGING).copy(timeLeftMs = 7_200_000).timeLeftText)
        assertNull(reading(5.0).copy(timeLeftMs = 7_200_000).timeLeftText)
        assertNull(reading(-2.0, mode = ChargeMode.DISCHARGING).timeLeftText)
    }

    @Test fun pausedOrInvalidSampleCannotCompleteAnOldWarning() {
        val bench = Bench()
        bench.minutes(30, reading(14.0))
        assertNull(bench.minutes(1, reading(4.0)))
        bench.now += 180_000
        assertNull(bench.learner.observe(reading(4.0), bench.now))
        assertNull(bench.minutes(1, reading(4.0)))
        assertNull(bench.learner.observe(reading(Double.NaN), bench.now+1_000))
        assertNull(bench.learner.observe(reading(4.0), bench.now+2_000))
        assertEquals(UsualPower(), UsualPower.decode("2147483647;10"))
    }
    @Test fun fullNativeAccumulatorMatchesFallbackAcrossChargerAndClockChanges() {
        if (java.lang.Boolean.getBoolean("n2k02.native.required")) assertTrue(NativeApp.AVAILABLE)
        val a = mutableMapOf<String, String>()
        val b = mutableMapOf<String, String>()
        val native = ChargeLearner({ a[it] }, { k,v -> a[k]=v })
        val kotlin = ChargeLearner({ b[it] }, { k,v -> b[k]=v }, useNative = false)
        val rng = java.util.Random(42)
        var now = 0L
        repeat(6000) { i ->
            now += when { i % 191 == 0 -> 120_000L; i % 149 == 0 -> -90_000L; else -> rng.nextInt(2000).toLong() }
            val source = if (i % 1800 < 1600) PowerSource.USB else PowerSource.AC
            val watts = if (i % 83 == 0) Double.NaN else if (i % 3600 < 2400) 14.0 else 4.0
            val sample = reading(watts, source = source, mode = if (i % 701 == 0) ChargeMode.DISCHARGING else ChargeMode.CHARGING)
            assertEquals(kotlin.observe(sample, now), native.observe(sample, now))
            assertEquals(b, a)
        }
    }
    @Test fun nativePaceAndClassificationMatchPortable() {
        if (java.lang.Boolean.getBoolean("n2k02.native.required")) assertTrue(NativeApp.AVAILABLE)
        val a=RefreshPace()
        val b=RefreshPace(false)
        val rng=java.util.Random(431)
        repeat(20000) { i ->
            val sample=reading(if(i%71==0) Double.NaN else if(i%31==0) 12.0 else 10.0,
                source=PowerSource.entries[(i/100)%PowerSource.entries.size],
                mode=ChargeMode.entries[(i/200)%ChargeMode.entries.size],
                temp=if(i%83==0) 42.0 else 25.0).copy(level=if(i%97==0) null else (i/20)%101,
                powerW=if(i%101==0) null else if(i%71==0) Double.NaN else if(i%31==0) 12.0 else 10.0)
            val saved=1+rng.nextInt(10)
            val auto=i%43!=0
            val saver=i%53==0
            assertEquals(b.next(saved,auto,saver,sample.takeUnless { i%109==0 }),a.next(saved,auto,saver,sample.takeUnless { i%109==0 }))
            assertEquals(ChargeLearner.bucketOf(sample,false),ChargeLearner.bucketOf(sample))
            assertEquals(insightFor(sample,"learned",false),insightFor(sample,"learned"))
        }
    }
}

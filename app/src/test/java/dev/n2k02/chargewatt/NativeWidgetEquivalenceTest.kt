package dev.n2k02.chargewatt

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class NativeWidgetEquivalenceTest {
    private val reading = BatteryReading(40,900.0,5.0,4.5,30.0,ChargeMode.CHARGING,PowerSource.AC,"Good",10,0)

    @Test fun actualVisualPayloadIncludingAccessibilityAlwaysMatchesOriginal() {
        if(java.lang.Boolean.getBoolean("n2k02.native.required")) assertTrue(NativeApp.AVAILABLE)
        val cache=WidgetVisualCache()
        val reference=WidgetVisualCache(false)
        val first=cache.resolve(reading,"W")
        val jitter=reading.copy(currentMa=900.01,powerW=4.5001,voltageV=5.001,temperatureC=30.01)
        if(NativeApp.AVAILABLE) assertSame(first,cache.resolve(jitter,"W"))
        val rng=java.util.Random(721)
        val base=listOf(-10000.0,-1000.0,-100.0,-10.0,-0.5,-0.0,0.0,0.5,10.0,100.0,1000.0,10000.0,900.5,4.505,30.5)
        repeat(4000) { i ->
            val unit=if(i%2==0)"W" else "mA"
            val a=reading.copy(currentMa=base[rng.nextInt(base.size)]+(rng.nextDouble()-.5),
                powerW=base[rng.nextInt(base.size)]+(rng.nextDouble()-.5)/100,
                voltageV=3.0+rng.nextDouble()*3,temperatureC=base[rng.nextInt(base.size)]+(rng.nextDouble()-.5),
                mode=ChargeMode.entries[rng.nextInt(ChargeMode.entries.size)],
                source=PowerSource.entries[rng.nextInt(PowerSource.entries.size)])
            val b=a.copy(currentMa=a.currentMa!!+(rng.nextDouble()-.5)/10,
                powerW=a.powerW!!+(rng.nextDouble()-.5)/1000,
                voltageV=a.voltageV!!+(rng.nextDouble()-.5)/1000,
                temperatureC=a.temperatureC!!+(rng.nextDouble()-.5)/10)
            for(sample in listOf(a,b,a.copy(currentMa=null),b.copy(currentMa=null))) {
                assertEquals(reference.resolve(sample,unit),cache.resolve(sample,unit))
            }
        }
        val changed=listOf(reading.copy(currentMa=-.001),reading.copy(currentMa=0.0),reading.copy(currentMa=-0.0),
            reading.copy(powerW=null),reading.copy(mode=ChargeMode.FULL),reading.copy(source=PowerSource.WIRELESS))
        for(sample in changed) assertEquals(reference.resolve(sample,"W"),cache.resolve(sample,"W"))
    }

    @Test fun sustainedSmallJitterAvoidsFormatterAllocationsAndBenchmarksAgainstPriorCache() {
        assumeTrue(NativeApp.AVAILABLE)
        val values=List(5000){ i -> reading.copy(currentMa=900.0+i%100/10000.0,
            powerW=4.5+i%100/100000.0,voltageV=5.0+i%100/100000.0,temperatureC=30.0+i%100/10000.0) }
        fun run(native:Boolean):Pair<Long,Int> {
            val cache=WidgetVisualCache(native)
            var prev:WidgetVisual?=null;var builds=0
            val start=System.nanoTime()
            for(value in values) {
                val visual=cache.resolve(value,"W")
                if(visual!==prev) builds++
                assertEquals("+4.50W",visual.primary)
                prev=visual
            }
            return (System.nanoTime()-start) to builds
        }
        repeat(2){run(false);run(true)}
        val original=run(false);val modern=run(true)
        assertEquals(values.size,original.second)
        assertEquals(1,modern.second)
        println("Widget jitter 5000 samples prior=${original.first}ns ${original.second} visual builds; Rust filter=${modern.first}ns ${modern.second} visual builds (synthetic, not battery benchmark)")
    }
}

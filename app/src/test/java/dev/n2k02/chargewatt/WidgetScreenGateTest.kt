package dev.n2k02.chargewatt

import java.io.File
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The widget must not drain the battery while nobody can see it. */
class WidgetScreenGateTest {
    @Test fun samplingNeverWaitsWhileTheScreenIsOn() = runBlocking {
        assertFalse(withTimeout(1_000) { WidgetScreenGate().awaitOn() })
    }

    @Test fun samplingWaitsForTheScreenAndThenReportsThatItWoke() = runBlocking {
        val gate = WidgetScreenGate()
        gate.set(false)
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { gate.awaitOn() }
        assertFalse(waiting.isCompleted)
        gate.setActivityResumed(true)
        gate.set(true)
        assertFalse(waiting.isCompleted)
        gate.setActivityResumed(false)
        gate.set(true)
        assertTrue(withTimeout(1_000) { waiting.await() })
    }

    @Test fun intervalEndsEarlyWhenTheScreenTurnsOff() = runBlocking {
        val gate = WidgetScreenGate()
        val sleeping = async(start = CoroutineStart.UNDISPATCHED) { gate.sleep(60_000) }
        gate.set(false)
        withTimeout(1_000) { sleeping.await() }
        assertEquals(Unit, withTimeout(1_000) { gate.sleep(60_000) })
    }

    @Test fun visibleActivityOwnsSamplingWithoutPeriodicWakeAndHomeReturnsIt() = runBlocking {
        val gate = WidgetScreenGate()
        gate.setActivityResumed(true)
        var blocked = 0
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { gate.awaitOn { blocked++ } }
        assertEquals(1, blocked)
        assertFalse(waiting.isCompleted)
        // Several screen/owner changes still cannot release a false gate.
        gate.set(false)
        gate.setActivityResumed(false)
        assertFalse(waiting.isCompleted)
        gate.setActivityResumed(true)
        gate.set(true)
        assertFalse(waiting.isCompleted)
        gate.setActivityResumed(false)
        assertTrue(withTimeout(1000) { waiting.await() })
        assertTrue(gate.maySample)
        assertEquals(1, blocked)
    }

    @Test fun resumedActivityInterruptsThePendingWidgetInterval() = runBlocking {
        val gate = WidgetScreenGate()
        val sleeping = async(start = CoroutineStart.UNDISPATCHED) { gate.sleep(60_000) }
        gate.setActivityResumed(true)
        withTimeout(1_000) { sleeping.await() }
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { gate.awaitOn() }
        assertFalse(waiting.isCompleted)
        gate.setActivityResumed(false)
        assertTrue(withTimeout(1_000) { waiting.await() })
    }

    @Test fun serviceListensForTheScreenAndRefreshesOnWake() {
        val service = listOf(File("src/main/java/dev/n2k02/chargewatt/WidgetPollingService.kt"),
            File("app/src/main/java/dev/n2k02/chargewatt/WidgetPollingService.kt"))
            .first { it.isFile }.readText()
        assertTrue(service.contains("addAction(Intent.ACTION_SCREEN_ON)"))
        assertTrue(service.contains("addAction(Intent.ACTION_SCREEN_OFF)"))
        assertTrue(service.contains("val woke = screen.awaitOn"))
        assertTrue(service.contains("if (!screen.maySample) continue"))
        assertTrue(service.contains("force = woke"))
    }
}

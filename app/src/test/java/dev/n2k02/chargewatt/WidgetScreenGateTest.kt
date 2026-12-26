package dev.n2k02.chargewatt

import android.content.Intent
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
        gate.onAction(Intent.ACTION_SCREEN_OFF)
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { gate.awaitOn() }
        assertFalse(waiting.isCompleted)
        gate.onAction(Intent.ACTION_BATTERY_CHANGED)
        assertFalse(waiting.isCompleted)
        gate.onAction(Intent.ACTION_SCREEN_ON)
        assertTrue(withTimeout(1_000) { waiting.await() })
    }

    @Test fun intervalEndsEarlyWhenTheScreenTurnsOff() = runBlocking {
        val gate = WidgetScreenGate()
        val sleeping = async(start = CoroutineStart.UNDISPATCHED) { gate.sleep(60_000) }
        gate.onAction(Intent.ACTION_SCREEN_OFF)
        withTimeout(1_000) { sleeping.await() }
        assertEquals(Unit, withTimeout(1_000) { gate.sleep(60_000) })
    }

    @Test fun serviceListensForTheScreenAndRefreshesOnWake() {
        val service = listOf(File("src/main/java/dev/n2k02/chargewatt/WidgetPollingService.kt"),
            File("app/src/main/java/dev/n2k02/chargewatt/WidgetPollingService.kt"))
            .first { it.isFile }.readText()
        assertTrue(service.contains("addAction(Intent.ACTION_SCREEN_ON)"))
        assertTrue(service.contains("addAction(Intent.ACTION_SCREEN_OFF)"))
        assertTrue(service.contains("val woke = screen.awaitOn()"))
        assertTrue(service.contains("force = woke"))
    }
}

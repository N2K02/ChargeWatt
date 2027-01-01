package dev.n2k02.chargewatt

import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import java.util.Locale
import kotlin.math.abs

/** What is normal for one charger type in one part of the battery. Recent minutes count most. */
internal data class UsualPower(val minutes: Int = 0, val watts: Double = 0.0) {
    fun learn(average: Double): UsualPower {
        val weight = maxOf(1.0 / (minutes + 1), MIN_WEIGHT)
        return UsualPower((minutes + 1).coerceAtMost(MAX_MINUTES), watts + (average - watts) * weight)
    }
    fun encode(): String = "$minutes;$watts"

    companion object {
        private const val MIN_WEIGHT = 0.02
        private const val MAX_MINUTES = 100_000
        fun decode(text: String?): UsualPower {
            val parts = text?.split(';') ?: return UsualPower()
            val minutes = parts.getOrNull(0)?.toIntOrNull()?.takeIf { it in 1..MAX_MINUTES } ?: return UsualPower()
            val watts = parts.getOrNull(1)?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: return UsualPower()
            return UsualPower(minutes, watts)
        }
    }
}

/**
 * Learns this phone's usual charging power from one-minute averages, on the phone only.
 * Charging slows as the battery fills, so each charger type is compared within the same range.
 */
internal class ChargeLearner(private val load: (String) -> String?, private val save: (String, String) -> Unit,
                             private val useNative: Boolean = true) {
    private var bucket: String? = null
    private var startedAt = 0L
    private var sum = 0.0
    private var count = 0
    private var slowMinutes = 0
    private var verdict: String? = null
    private val nativeLearned by lazy { DoubleArray(1) }
    private val nativeSample by lazy { DoubleArray(2) }

    @Synchronized fun observe(reading: BatteryReading, now: Long): String? {
        val watts = reading.powerW
        val key = bucketOf(reading)
        if (key == null || watts == null || !watts.isFinite() || now < 0) {
            reset()
            return null
        }
        // Native owns the complete bounded minute accumulator and its temporal reset decision.
        // Persistence, charger identity and warning strings stay in the Android layer.
        if (useNative && NativeApp.AVAILABLE) {
            val status = try {
                NativeApp.chargeSample(now, startedAt, count, sum, watts, key == bucket, nativeSample)
            } catch (_: LinkageError) { -2 }
            if (status == -1) { reset(); return null }
            if (status in 0..3 && nativeSample[0].isFinite() &&
                nativeSample[1] in 1.0..Int.MAX_VALUE.toDouble() && nativeSample[1] == nativeSample[1].toInt().toDouble()) {
                if (status and 1 != 0) {
                    reset()
                    bucket = key
                    startedAt = now
                }
                sum = nativeSample[0]
                count = nativeSample[1].toInt()
                if (status and 2 != 0) finishMinute(key, now)
                return verdict
            }
        }
        // A pause, a clock jump or another charger starts a new minute; nothing spans it.
        if (key != bucket || now < startedAt || now - startedAt >= MINUTE_MS * 2) {
            // Two warnings must be consecutive observed minutes, not separated by a pause.
            reset()
            bucket = key
            startedAt = now
            sum = 0.0
            count = 0
        }
        val nextSum = sum + watts
        if (!nextSum.isFinite() || count == Int.MAX_VALUE) { reset(); return null }
        sum = nextSum
        count++
        if (now - startedAt >= MINUTE_MS && count >= MIN_SAMPLES) finishMinute(key, now)
        return verdict
    }

    private fun finishMinute(key: String, now: Long) {
        val average = sum / count
        if (!average.isFinite()) { reset(); return }
        val usual = UsualPower.decode(load(key))
        val nativeSlow = if (useNative && NativeApp.AVAILABLE) {
            try { NativeApp.chargeMinute(usual.minutes, usual.watts, average, slowMinutes, nativeLearned) }
            catch (_: LinkageError) { -1 }
        } else -1
        if (nativeSlow >= 0) {
            slowMinutes = nativeSlow.coerceAtMost(2)
        } else {
            val slow = usual.minutes >= ENOUGH_MINUTES && usual.watts >= MIN_USUAL_WATTS && average < usual.watts * SLOW_SHARE
            slowMinutes = if (slow) (slowMinutes + 1).coerceAtMost(2) else 0
        }
        verdict = if (slowMinutes >= 2) String.format(Locale.US,
            "Charging slower than usual: %.1f W now, about %.1f W is normal with this charger type. Try another cable or charger.",
            maxOf(average, 0.0), usual.watts) else null
        if (average > 0.0) {
            val learned = if (nativeSlow >= 0)
                UsualPower((usual.minutes + 1).coerceAtMost(100_000), nativeLearned[0])
            else usual.learn(average)
            save(key, learned.encode())
        }
        startedAt = now
        sum = 0.0
        count = 0
    }

    private fun reset() {
        bucket = null
        startedAt = 0L
        sum = 0.0
        count = 0
        slowMinutes = 0
        verdict = null
    }

    companion object {
        const val MINUTE_MS = 60_000L
        const val ENOUGH_MINUTES = 15
        private const val MIN_SAMPLES = 5
        private const val MIN_USUAL_WATTS = 3.0
        private const val SLOW_SHARE = 0.5

        fun bucketOf(reading: BatteryReading): String? {
            val level = reading.level ?: return null
            if (reading.mode != ChargeMode.CHARGING ||
                reading.source !in setOf(PowerSource.AC, PowerSource.USB, PowerSource.WIRELESS)) return null
            val range = when { level < 50 -> "low"; level < 80 -> "mid"; else -> "high" }
            return "usual_${reading.source}_$range"
        }
    }
}

/** The one thing worth saying right now, or null. Heat explains slow charging better than a cable does. */
internal fun insightFor(reading: BatteryReading?, learned: String?): String? {
    if (reading == null) return null
    val hot = reading.temperatureC?.let { it >= 42.0 } == true
    return when {
        hot && reading.mode == ChargeMode.CHARGING ->
            "The battery is warm (${reading.tempText}), so Android may slow charging down. Moving it off soft surfaces helps."
        hot -> "The battery is warm (${reading.tempText}). Closing heavy apps helps it cool."
        else -> learned
    }
}

/**
 * Automatic refresh: the saved interval stays the fastest pace, used while readings move. Steady
 * readings double the wait, up to five seconds, and battery saver uses ten.
 */
internal class RefreshPace {
    private var seconds = 0
    private var last: BatteryReading? = null

    @Synchronized fun next(saved: Int, automatic: Boolean, saver: Boolean, reading: BatteryReading?): Int {
        val previous = last
        last = reading
        if (!automatic) return saved.also { seconds = it }
        if (saver) return maxOf(saved, SAVER_SECONDS).also { seconds = saved }
        seconds = if (steady(previous, reading)) (maxOf(seconds, saved) * 2).coerceAtMost(maxOf(saved, STEADY_SECONDS))
            else saved
        return seconds
    }

    private fun steady(before: BatteryReading?, now: BatteryReading?): Boolean {
        if (before == null || now == null) return false
        if (before.mode != now.mode || before.source != now.source || before.level != now.level) return false
        val a = before.powerW ?: return now.powerW == null
        val b = now.powerW ?: return false
        return abs(a - b) <= maxOf(0.2, abs(a) * 0.05)
    }

    companion object {
        const val STEADY_SECONDS = 5
        const val SAVER_SECONDS = 10
    }
}

/** Android side of the two above: private storage, at most one small write a minute while charging. */
internal object ChargeInsights {
    private const val FILE = "charge_insights"
    @Volatile private var learner: ChargeLearner? = null

    fun observe(context: Context, reading: BatteryReading): String? {
        val active = learner ?: synchronized(this) {
            learner ?: context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).let { prefs ->
                ChargeLearner({ prefs.getString(it, null) }, { key, value -> prefs.edit().putString(key, value).apply() })
            }.also { learner = it }
        }
        return active.observe(reading, SystemClock.elapsedRealtime())
    }

    fun batterySaver(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
}

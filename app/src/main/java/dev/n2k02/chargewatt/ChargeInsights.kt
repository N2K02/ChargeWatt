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
        val key = bucketOf(reading, useNative)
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

        private val keys = listOf(PowerSource.AC,PowerSource.USB,PowerSource.WIRELESS).flatMap { source ->
            listOf("low","mid","high").map { range -> "usual_${source}_$range" }
        }

        fun bucketOf(reading: BatteryReading, native: Boolean = true): String? {
            val level = reading.level ?: return null
            if (native && NativeApp.AVAILABLE) {
                val code = try { NativeApp.chargeBucket(reading.mode.ordinal,reading.source.ordinal,level,true) }
                    catch (_: LinkageError) { -2 }
                if (code == -1) return null
                if (code in keys.indices) return keys[code]
            }
            if (reading.mode != ChargeMode.CHARGING || reading.source.ordinal !in 1..3) return null
            val range = when { level < 50 -> 0; level < 80 -> 1; else -> 2 }
            return keys[(reading.source.ordinal-1)*3+range]
        }
    }
}

/** The one thing worth saying right now, or null. Heat explains slow charging better than a cable does. */
internal fun insightFor(reading: BatteryReading?, learned: String?, native: Boolean = true): String? {
    if (reading == null) return null
    val nativeReason = if (native && NativeApp.AVAILABLE) try { NativeApp.chargeInsight(reading.mode.ordinal,reading.temperatureC ?: Double.NaN) } catch (_: LinkageError) { -1 } else -1
    val reason = if (nativeReason in 0..2) nativeReason else if ((reading.temperatureC ?: Double.NaN) >= 42.0) { if (reading.mode == ChargeMode.CHARGING) 1 else 2 } else 0
    return when (reason) {
        1 ->
            "The battery is warm (${reading.tempText}), so Android may slow charging down. Moving it off soft surfaces helps."
        2 -> "The battery is warm (${reading.tempText}). Closing heavy apps helps it cool."
        else -> learned
    }
}

/**
 * Automatic refresh: the saved interval stays the fastest pace, used while readings move. Steady
 * readings double the wait, up to five seconds, and battery saver uses ten.
 */
internal class RefreshPace(private val useNative: Boolean = true) {
    private var seconds = 0
    private var previous = -1L
    var nativeApplied = false
        private set
    private var previousPower = 0.0

    @Synchronized fun next(saved: Int, automatic: Boolean, saver: Boolean, reading: BatteryReading?): Int {
        // Encode all original comparison fields, including nullable level/power.
        // Int level spans all signed values; a separate presence bit distinguishes null.
        val current = reading?.let {
            val levelBits = if (it.level == null) 0L else (1L shl 32) or (it.level.toLong() and 0xffffffffL)
            (levelBits shl 6) or (it.mode.ordinal.toLong() shl 4) or (it.source.ordinal.toLong() shl 1) or
                (if (it.powerW == null) 0L else 1L)
        } ?: -1L
        val power = reading?.powerW ?: 0.0
        val old = previous
        val oldPower = previousPower
        previous = current
        previousPower = power
        if (useNative && NativeApp.AVAILABLE) {
            val pair = try { NativeApp.refreshDecision(saved,automatic,saver,old,oldPower,seconds,current,power) }
                catch (_: LinkageError) { -1L }
            if (pair >= 0) {
                nativeApplied = true
                seconds = (pair ushr 32).toInt()
                return pair.toInt()
            }
        }
        if (!automatic) return saved.also { seconds = it }
        if (saver) return maxOf(saved, SAVER_SECONDS).also { seconds = saved }
        val steady = old >= 0 && old == current && (current and 1L == 0L ||
            abs(oldPower - power) <= maxOf(0.2,abs(oldPower)*0.05))
        seconds = if (steady) (maxOf(seconds,saved).toLong()*2L).coerceAtMost(maxOf(saved,STEADY_SECONDS).toLong()).toInt() else saved
        return seconds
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

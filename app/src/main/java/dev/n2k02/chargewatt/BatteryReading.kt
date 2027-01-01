package dev.n2k02.chargewatt

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import java.util.Locale
import kotlin.math.abs

enum class ChargeMode { CHARGING, DISCHARGING, FULL, IDLE }
enum class PowerSource { BATTERY, AC, USB, WIRELESS, UNKNOWN }

data class BatteryReading(
    val level: Int?,
    val currentMa: Double?,
    val voltageV: Double?,
    val powerW: Double?,
    val temperatureC: Double?,
    val mode: ChargeMode,
    val source: PowerSource,
    val health: String,
    val cycleCount: Int?,
    val sampledAtMs: Long,
    val timeToFullMs: Long? = null,
    val timeLeftMs: Long? = null,
) {
    /** Short label for the battery card; absent unless Android has an estimate. */
    val timeToFullText: String? get() =
        BatteryMath.duration(timeToFullMs.takeIf { mode == ChargeMode.CHARGING })?.let { "Full in $it" }
    /** Android's own prediction from how this phone is used. */
    val timeLeftText: String? get() =
        BatteryMath.duration(timeLeftMs.takeIf { mode == ChargeMode.DISCHARGING })?.let { "About $it left" }
    val timeToFullValue: String get() = when (mode) {
        ChargeMode.CHARGING -> BatteryMath.duration(timeToFullMs) ?: "Calculating"
        ChargeMode.FULL -> "Full"
        else -> "Not charging"
    }
    val signedWatts: String get() = BatteryMath.formatSigned(powerW, "W", 2)
    val signedCurrent: String get() = BatteryMath.formatSigned(currentMa, "mA", 0)
    val voltageText: String get() = voltageV?.let { "%.2f V".format(Locale.US, it) } ?: "— V"
    val tempText: String get() = temperatureC?.let { "%.1f °C".format(Locale.US, it) } ?: "— °C"
    val levelText: String get() = level?.let { "$it%" } ?: "—%"
    val powerSourceText: String get() = when (source) {
        PowerSource.BATTERY -> "Battery"
        PowerSource.AC -> "AC charger"
        PowerSource.USB -> "USB charger"
        PowerSource.WIRELESS -> "Wireless Qi"
        PowerSource.UNKNOWN -> "Unknown charger"
    }
    val statusText: String get() = when {
        // Charge state is authoritative for whether charging is actually happening.
        mode == ChargeMode.DISCHARGING -> "Discharging"
        mode == ChargeMode.FULL && source == PowerSource.WIRELESS -> "Wireless Qi · Full"
        mode == ChargeMode.FULL -> "Full"
        mode == ChargeMode.IDLE -> if (source == PowerSource.UNKNOWN) "State unknown" else "Not charging"
        mode == ChargeMode.CHARGING && source == PowerSource.WIRELESS && (currentMa ?: 0.0) < 0.0 ->
            "Wireless Qi · net battery drain"
        mode == ChargeMode.CHARGING && (currentMa ?: 0.0) < 0.0 -> "Plugged in · net drain"
        mode == ChargeMode.CHARGING -> when (source) {
            PowerSource.WIRELESS -> "Wireless Qi"
            PowerSource.AC -> "AC charging"
            PowerSource.USB -> "USB charging"
            PowerSource.BATTERY -> "Charging"
            PowerSource.UNKNOWN -> "Charging"
        }
        else -> "Unknown"
    }
    fun sameContent(other: BatteryReading): Boolean =
        level == other.level && java.util.Objects.equals(currentMa, other.currentMa) &&
            java.util.Objects.equals(voltageV, other.voltageV) && java.util.Objects.equals(powerW, other.powerW) &&
            java.util.Objects.equals(temperatureC, other.temperatureC) && mode == other.mode && source == other.source &&
            health == other.health && cycleCount == other.cycleCount && timeToFullMs == other.timeToFullMs && timeLeftMs == other.timeLeftMs
    fun fingerprint(unit: String, theme: String): String =
        listOf(mode, source, signedWatts, signedCurrent, voltageText, tempText, levelText, theme, unit).joinToString("|")
}

object BatteryMath {
    const val DEFAULT_REFRESH_SECONDS = 1
    fun refreshSeconds(requested: Int): Int = requested.coerceIn(1, 10)
    /** Android's own estimate, rounded up to whole minutes; nothing is extrapolated here. */
    fun duration(ms: Long?): String? {
        if (ms == null || ms <= 0L) return null
        val minutes = (ms + 59_999L) / 60_000L
        return when {
            minutes < 60 -> "$minutes min"
            minutes % 60 == 0L -> "${minutes / 60} h"
            else -> "${minutes / 60} h ${minutes % 60} min"
        }
    }
    fun health(raw: Int?): String = when (raw) {
        BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
        BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheated"
        BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
        BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Overvoltage"
        BatteryManager.BATTERY_HEALTH_COLD -> "Too cold"
        BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "Failure"
        else -> "Unknown"
    }
    fun watts(currentMicroAmps: Int?, voltageMilliVolts: Int?): Double? {
        if (currentMicroAmps == null || voltageMilliVolts == null) return null
        if (currentMicroAmps == Int.MIN_VALUE || voltageMilliVolts <= 0) return null
        if (abs(currentMicroAmps.toLong()) > 20_000_000L) return null
        return currentMicroAmps.toDouble() * voltageMilliVolts / 1_000_000_000.0
    }
    fun formatSigned(value: Double?, unit: String, digits: Int): String {
        if (value == null || !value.isFinite()) return "— $unit"
        val number = "%."+digits+"f"
        val magnitude = String.format(Locale.US, number, abs(value))
        return (if (value > 0) "+" else if (value < 0) "−" else "") + magnitude + " " + unit
    }
    // EXTRA_PLUGGED can contain multiple flags on some device implementations.
    // Prefer wireless for a Qi pad, then USB, then AC.
    fun source(plugged: Int): PowerSource = when {
        plugged == 0 -> PowerSource.BATTERY
        plugged and BatteryManager.BATTERY_PLUGGED_WIRELESS != 0 -> PowerSource.WIRELESS
        plugged and BatteryManager.BATTERY_PLUGGED_USB != 0 -> PowerSource.USB
        plugged and BatteryManager.BATTERY_PLUGGED_AC != 0 -> PowerSource.AC
        else -> PowerSource.UNKNOWN
    }
    fun mode(status: Int, plugged: Int): ChargeMode = when (status) {
        BatteryManager.BATTERY_STATUS_FULL -> ChargeMode.FULL
        BatteryManager.BATTERY_STATUS_CHARGING -> ChargeMode.CHARGING
        BatteryManager.BATTERY_STATUS_DISCHARGING -> ChargeMode.DISCHARGING
        else -> ChargeMode.IDLE
    }
}

object ChargeWattSettings {
    private const val FILE = "chargewatt"
    private const val KEY_INTERVAL = "refresh_seconds"
    private const val KEY_START_ON_BOOT = "start_on_boot"
    private const val KEY_THEME = "widget_theme"
    private const val KEY_BORDER = "widget_border"
    private const val KEY_UNIT = "primary_unit"
    private const val KEY_AUTO_REFRESH = "automatic_refresh"
    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    fun startOnBoot(context: Context): Boolean = prefs(context).getBoolean(KEY_START_ON_BOOT, true)
    fun setStartOnBoot(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_START_ON_BOOT, value).apply()
    }
    fun interval(context: Context): Int =
        BatteryMath.refreshSeconds(prefs(context).getInt(KEY_INTERVAL, BatteryMath.DEFAULT_REFRESH_SECONDS))
    fun setInterval(context: Context, value: Int) {
        prefs(context).edit().putInt(KEY_INTERVAL, BatteryMath.refreshSeconds(value)).apply()
    }
    fun automaticRefresh(context: Context): Boolean = prefs(context).getBoolean(KEY_AUTO_REFRESH, true)
    fun setAutomaticRefresh(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_REFRESH, value).apply()
    }
    fun theme(context: Context): String = WidgetAppearancePolicy.selected(prefs(context).getString(KEY_THEME, null))
    fun setTheme(context: Context, value: String) {
        val stored = WidgetAppearancePolicy.stored(value)
        prefs(context).edit().apply {
            if (stored == null) remove(KEY_THEME) else putString(KEY_THEME, stored)
        }.apply()
    }
    fun showBorder(context: Context): Boolean = prefs(context).getBoolean(KEY_BORDER, true)
    fun setShowBorder(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_BORDER, value).apply()
    }
    fun removeLegacyEvents(context: Context) {
        val settings = prefs(context)
        if (!settings.getBoolean("legacy_events_deleted_v1", false)) {
            context.deleteSharedPreferences("chargewatt_events")
            settings.edit().putBoolean("legacy_events_deleted_v1", true).apply()
        }
    }
    fun unit(context: Context): String = prefs(context).getString(KEY_UNIT, "W") ?: "W"
    fun setUnit(context: Context, value: String) {
        prefs(context).edit().putString(KEY_UNIT, if (value == "mA") value else "W").apply()
    }
}

object BatteryEventDiagnostics {
    /** Include the raw Android extras and decoded Qi bit for logcat diagnosis. */
    fun describe(status: Int, plugged: Int): String {
        val statusName = when (status) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "CHARGING"
            BatteryManager.BATTERY_STATUS_DISCHARGING -> "DISCHARGING"
            BatteryManager.BATTERY_STATUS_FULL -> "FULL"
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "NOT_CHARGING"
            BatteryManager.BATTERY_STATUS_UNKNOWN -> "UNKNOWN"
            else -> "STATUS_$status"
        }
        val source = if (plugged >= 0) BatteryMath.source(plugged) else PowerSource.UNKNOWN
        val wirelessQi = plugged >= 0 &&
            (plugged and BatteryManager.BATTERY_PLUGGED_WIRELESS != 0)
        return "EXTRA_STATUS=$status($statusName) EXTRA_PLUGGED=$plugged(source=$source, wirelessQi=$wirelessQi)"
    }
}

/** The estimate moves slowly, so the 1 Hz dashboard asks Android for it at most every 15 s. */
internal class ChargeTimeCache(private val maxAgeMs: Long = 15_000L,
                               private val wanted: ChargeMode = ChargeMode.CHARGING) {
    private var readAt: Long? = null
    private var value: Long? = null

    @Synchronized fun get(mode: ChargeMode, now: Long, read: () -> Long): Long? {
        if (mode != wanted) {
            readAt = null
            value = null
            return null
        }
        val last = readAt
        if (last == null || now < last || now - last >= maxAgeMs) {
            value = read().takeIf { it > 0L }
            readAt = now
        }
        return value
    }
}

object BatterySampler {
    // The resumed activity caches ACTION_BATTERY_CHANGED, avoiding 1Hz sticky
    // broadcast reads. Workers use a single sticky query when not in foreground.
    @Volatile private var latestIntent: Intent? = null
    fun remember(intent: Intent?) {
        if (intent?.action == Intent.ACTION_BATTERY_CHANGED) latestIntent = intent
    }
    fun clear() { latestIntent = null }
    fun describeFreshSnapshot(context: Context): String {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
            ?: BatteryManager.BATTERY_STATUS_UNKNOWN
        val plugged = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1) ?: -1
        return BatteryEventDiagnostics.describe(status, plugged)
    }
    fun read(context: Context, freshSnapshot: Boolean = false,
             includeChargeTime: Boolean = false): BatteryReading {
        val battery = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        // A forced power-transition refresh must never reuse a potentially stale
        // foreground snapshot (e.g. immediately after USB is unplugged).
        val intent = if (freshSnapshot) {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } else latestIntent ?: context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
            ?: BatteryManager.BATTERY_STATUS_UNKNOWN
        val plugged = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 0) ?: 0
        val rawLevel = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val normalized = BatterySnapshotNormalizer.normalize(
            rawLevel, scale,
            battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW),
            intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0,
            intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE,
            intent?.getIntExtra("android.os.extra.CYCLE_COUNT", -1) ?: -1,
            status, plugged,
        )
        val health = BatteryMath.health(intent?.getIntExtra(BatteryManager.EXTRA_HEALTH, -1))
        val mode = normalized.mode
        return BatteryReading(
            level = normalized.level,
            currentMa = normalized.currentMa,
            voltageV = normalized.voltageV,
            powerW = normalized.powerW,
            temperatureC = normalized.temperatureC,
            mode = mode,
            source = normalized.source,
            health = health,
            cycleCount = normalized.cycles,
            sampledAtMs = System.currentTimeMillis(),
            timeToFullMs = if (includeChargeTime) chargeTime(battery, mode) else null,
            timeLeftMs = if (includeChargeTime) timeLeft(context, mode) else null,
        )
    }

    private val timeLeftCache = ChargeTimeCache(maxAgeMs = 60_000L, wanted = ChargeMode.DISCHARGING)
    private fun timeLeft(context: Context, mode: ChargeMode): Long? =
        timeLeftCache.get(mode, SystemClock.elapsedRealtime()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                try {
                    context.getSystemService(android.os.PowerManager::class.java)
                        ?.batteryDischargePrediction?.toMillis() ?: -1L
                } catch (_: RuntimeException) { -1L }
            } else -1L
        }

    private val chargeTimeCache = ChargeTimeCache()
    private fun chargeTime(battery: BatteryManager, mode: ChargeMode): Long? {
        return chargeTimeCache.get(mode, SystemClock.elapsedRealtime()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                try { battery.computeChargeTimeRemaining() } catch (_: RuntimeException) { -1L }
            } else -1L
        }
    }
}

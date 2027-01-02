package dev.n2k02.chargewatt

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.SystemClock
import android.util.Log
import android.widget.RemoteViews
import dev.n2k02.theme.N2K02PlatformPalette
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import android.os.PowerManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Installed widget lifecycle owns its periodic fallback and sticky foreground sampler. */
class ChargeWattWidget : AppWidgetProvider() {
    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        // A launcher widget must never crash the host due to one scheduler error.
        try {
            WidgetRunState.setPaused(context, false)
            WidgetUpdater.invalidateWidgetIds()
            WidgetUpdater.scheduleFallback(context)
            WidgetPollingService.startIfNeeded(context)
        } catch (error: RuntimeException) {
            Log.e("ChargeWattStartup", "Widget enable failed", error)
        }
    }
    override fun onDisabled(context: Context) {
        WidgetUpdater.invalidateWidgetIds()
        WidgetUpdater.cancelFallback(context)
        WidgetUpdater.clearAll()
        WidgetPollingService.stop(context)
        super.onDisabled(context)
    }
    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        WidgetUpdater.invalidateWidgetIds()
        WidgetUpdater.clearDeleted(appWidgetIds)
        if (WidgetUpdater.widgetIds(context).isEmpty()) {
            WidgetUpdater.cancelFallback(context)
            WidgetPollingService.stop(context)
        }
        super.onDeleted(context, appWidgetIds)
    }
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        try {
            if (WidgetRunState.isPaused(context)) return
            WidgetUpdater.invalidateWidgetIds()
            WidgetUpdater.scheduleFallback(context)
            WidgetUpdater.refresh(context, force = true)
            WidgetPollingService.startIfNeeded(context)
        } catch (error: RuntimeException) {
            Log.e("ChargeWattStartup", "Widget update failed", error)
        }
    }
}

/** Fallback work is only needed when neither the Activity nor widget service is sampling. */
internal object WidgetSamplingPolicy {
    fun shouldSample(paused: Boolean, widgetsInstalled: Boolean,
                     activityResumed: Boolean, serviceRunning: Boolean, interactive: Boolean = true): Boolean =
        interactive && !paused && widgetsInstalled && !activityResumed && !serviceRunning
}

class ChargeWattWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result = try {
        val app = applicationContext
        if (WidgetSamplingPolicy.shouldSample(
                paused = WidgetRunState.isPaused(app),
                widgetsInstalled = WidgetUpdater.widgetIds(app).isNotEmpty(),
                activityResumed = WidgetPollingActivityState.resumed,
                serviceRunning = WidgetPollingActivityState.serviceRunning,
                interactive = app.getSystemService(PowerManager::class.java)?.isInteractive != false)) {
            WidgetUpdater.refresh(app)
        }
        Result.success()
    } catch (error: Exception) {
        // A device missing this optional telemetry must not enter a retry storm.
        Log.w("chargeWatt", "Deferred widget refresh failed; next cycle will check", error)
        Result.success()
    }
}

/** Quit is persistent: Android widget-provider events must never resurrect the polling job. */
object WidgetRunState {
    private const val FILE = "chargewatt_runner"
    fun isPaused(context: Context): Boolean =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean("paused", false)
    fun setPaused(context: Context, paused: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit().putBoolean("paused", paused).apply()
    }
}

/** Keep 4-digit mA values readable in narrow 1x1 Pixel launcher cells. */
enum class WidgetChargeIcon { AC, WIRELESS, DISCHARGING, FULL, IDLE }

object WidgetTextPolicy {
    fun current(currentMa: Double?): String {
        if (currentMa == null || !currentMa.isFinite()) return "—mA"
        val magnitude = kotlin.math.abs(currentMa)
        val sign = if (currentMa > 0.0) "+" else if (currentMa < 0.0) "−" else ""
        val pattern = when {
            magnitude >= 10_000.0 -> "%.1fA"
            magnitude >= 1000.0 -> "%.2fA"
            else -> "%.0fmA"
        }
        val amount = if (magnitude >= 1000.0) magnitude / 1000.0 else magnitude
        return sign + String.format(java.util.Locale.US, pattern, amount)
    }
    fun power(powerW: Double?): String {
        if (powerW == null || !powerW.isFinite()) return "—W"
        val magnitude = kotlin.math.abs(powerW)
        val sign = if (powerW > 0) "+" else if (powerW < 0) "−" else ""
        val pattern = if (magnitude >= 100.0) "%.0fW" else if (magnitude >= 10.0) "%.1fW" else "%.2fW"
        return sign + String.format(java.util.Locale.US, pattern, magnitude)
    }
    fun voltage(voltageV: Double?): String =
        if (voltageV == null || !voltageV.isFinite()) "—V"
        else String.format(java.util.Locale.US, "%.2fV", voltageV)


    fun temperature(reading: BatteryReading): String = reading.temperatureC
        ?.let { String.format(java.util.Locale.US, "%02d°", it.roundToInt()) } ?: "—°"
    fun level(reading: BatteryReading): String = reading.level?.coerceIn(0, 100)?.let { "$it%" } ?: "—%"
    fun chargeIcon(reading: BatteryReading): WidgetChargeIcon = when (reading.mode) {
        ChargeMode.DISCHARGING -> WidgetChargeIcon.DISCHARGING
        ChargeMode.FULL -> WidgetChargeIcon.FULL
        ChargeMode.CHARGING -> if (reading.source == PowerSource.WIRELESS) WidgetChargeIcon.WIRELESS else WidgetChargeIcon.AC
        ChargeMode.IDLE -> WidgetChargeIcon.IDLE
    }

    fun primary(reading: BatteryReading, unit: String): String =
        if (unit == "mA") current(reading.currentMa) else power(reading.powerW)
    fun secondary(reading: BatteryReading, unit: String): String =
        if (unit == "mA") power(reading.powerW) else current(reading.currentMa)
}

/** Exact visual/accessibility snapshot: one formatter pass, shared by every installed widget. */
internal data class WidgetVisual(val primary: String, val secondary: String, val voltage: String,
    val temperature: String, val level: String, val icon: WidgetChargeIcon,
    val draining: Boolean, val description: String)

/** The synchronized WidgetUpdater owns this one-entry cache. No timers, disk or global font state. */
internal class WidgetVisualCache(private val useNative: Boolean = true) {
    private var previous: BatteryReading? = null
    private var previousUnit: String? = null
    private var cached: WidgetVisual? = null

    fun resolve(value: BatteryReading, unit: String): WidgetVisual {
        val old = previous
        val known = cached
        if (old != null && known != null && unit == previousUnit && value.level == old.level &&
            value.mode == old.mode && value.source == old.source) {
            val exact = java.util.Objects.equals(value.currentMa, old.currentMa) &&
                java.util.Objects.equals(value.powerW, old.powerW) &&
                java.util.Objects.equals(value.voltageV, old.voltageV) &&
                java.util.Objects.equals(value.temperatureC, old.temperatureC)
            // The native gate only skips formatting when every visible and accessibility number
            // provably stays in its old display bucket. Near boundaries, format normally.
            val equivalent = !exact && useNative && NativeApp.AVAILABLE && try {
                NativeApp.widgetEquivalent(number(old.currentMa), number(value.currentMa),
                    number(old.powerW), number(value.powerW), number(old.voltageV), number(value.voltageV),
                    number(old.temperatureC), number(value.temperatureC))
            } catch (_: LinkageError) { false }
            if (exact || equivalent) return known
        }
        val temperature = WidgetTextPolicy.temperature(value)
        val level = WidgetTextPolicy.level(value)
        val visual = WidgetVisual(WidgetTextPolicy.primary(value, unit), WidgetTextPolicy.secondary(value, unit),
            WidgetTextPolicy.voltage(value.voltageV), temperature, level, WidgetTextPolicy.chargeIcon(value),
            value.currentMa?.let { it < 0.0 } ?: (value.mode == ChargeMode.DISCHARGING),
            "${value.statusText}, $temperature, $level, ${value.signedWatts}, ${value.signedCurrent}, ${value.voltageText}")
        previous = value
        previousUnit = unit
        cached = visual
        return visual
    }

    // NaN exclusively means missing to JNI; unsupported nonfinite real sensor values fail closed.
    private fun number(value: Double?): Double = when {
        value == null -> Double.NaN
        value.isFinite() -> value
        else -> Double.POSITIVE_INFINITY
    }

    fun clear() { previous = null; previousUnit = null; cached = null }
}

/** Pure policy for deciding when to use expensive full updates. */
object WidgetUpdatePolicy {
    fun needsFull(force: Boolean, themeChanged: Boolean, lastFullAt: Long?, now: Long, maxAgeMs: Long = 60_000L): Boolean =
        force || themeChanged || lastFullAt == null || now < lastFullAt || now - lastFullAt >= maxAgeMs
}

/**
 * In-process update cache. Never persist widget fingerprints every second:
 * that causes continual SharedPreferences disk writes and extra wakeups.
 */
object WidgetUpdater {
    private var paletteConfiguration: Configuration? = null
    private var systemPalette: N2K02PlatformPalette? = null
    private var systemPaletteKey = ""

    // WidgetUpdater is synchronized already. Re-resolve only after a real
    // configuration/wallpaper change, never on every battery sample.
    @Synchronized fun invalidatePalette() {
        paletteConfiguration = null
        systemPalette = null
        systemPaletteKey = ""
    }
    private fun palette(context: Context): N2K02PlatformPalette {
        val configuration = context.resources.configuration
        val cached = systemPalette
        if (cached != null && paletteConfiguration == configuration) return cached
        val result = N2K02PlatformPalette.resolve(context)
        paletteConfiguration = Configuration(configuration)
        systemPalette = result
        systemPaletteKey = listOf(result.darkTheme, result.surfaceContainer, result.outlineVariant,
            result.primary, result.onSurface, result.onSurfaceVariant).joinToString("|")
        return result
    }

    private const val WORK = "chargewatt-widget-fallback"
    private val fingerprints = mutableMapOf<Int, WidgetVisual>()
    private val visualCache = WidgetVisualCache()
    private val themes = mutableMapOf<Int, String>()
    private val lastFull = mutableMapOf<Int, Long>()
    private var cachedWidgetIds: IntArray? = null
    private val inventory = MutableStateFlow(0L)
    internal val inventoryRevision: StateFlow<Long> = inventory.asStateFlow()

    /** Widget-host inventory changes invalidate the cache and notify the visible add-widget card. */
    @Synchronized fun invalidateWidgetIds() {
        cachedWidgetIds = null
        inventory.value++
    }
    @Synchronized fun widgetIds(context: Context): IntArray {
        val cached = cachedWidgetIds
        if (cached != null) return cached.clone()
        val ids = AppWidgetManager.getInstance(context)
            .getAppWidgetIds(ComponentName(context, ChargeWattWidget::class.java))
        cachedWidgetIds = ids
        return ids.clone()
    }

    fun scheduleFallback(context: Context) {
        if (WidgetRunState.isPaused(context) || widgetIds(context).isEmpty()) return
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            WORK, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<ChargeWattWorker>(15, TimeUnit.MINUTES).build(),
        )
    }
    fun cancelFallback(context: Context) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK)
    }
    @Synchronized fun clearDeleted(ids: IntArray) {
        ids.forEach {
            fingerprints.remove(it)
            themes.remove(it)
            lastFull.remove(it)
        }
    }
    @Synchronized fun clearAll() {
        fingerprints.clear()
        visualCache.clear()
        invalidatePalette()
        themes.clear()
        lastFull.clear()
    }

    /**
     * First update is always full (necessary before Android accepts partial updates).
     * Partial updates contain text/color actions only, no bitmap or icon allocations.
     * A full replacement every 60 seconds caps cached RemoteViews action growth.
     */
    @Synchronized fun refresh(context: Context, reading: BatteryReading? = null, force: Boolean = false): BatteryReading? {
        if (WidgetRunState.isPaused(context)) return null
        val ids = widgetIds(context)
        if (ids.isEmpty()) return null // No installed widget: no battery-system call.
        val value = reading ?: BatterySampler.read(context, freshSnapshot = force)
        val unit = ChargeWattSettings.unit(context)
        val theme = ChargeWattSettings.theme(context)
        val showBorder = ChargeWattSettings.showBorder(context)
        val roles = if (theme == "system") palette(context) else null
        val styleKey = "$theme|border=$showBorder" + if (roles != null) "|$systemPaletteKey" else ""
        val visual = visualCache.resolve(value, unit)
        // Watch exact strings, icon, contrast and accessibility description. No
        // formatter/RemoteViews allocation when readings provably render identically.
        if (!force && ids.all { visual == fingerprints[it] && themes[it] == styleKey }) return value
        val now = SystemClock.elapsedRealtime()
        val full = mutableListOf<Int>()
        val partial = mutableListOf<Int>()
        for (id in ids) {
            if (!force && visual == fingerprints[id] && themes[id] == styleKey) continue
            if (WidgetUpdatePolicy.needsFull(force, themes[id] != styleKey, lastFull[id], now)) {
                full.add(id)
            } else {
                partial.add(id)
            }
        }
        if (full.isEmpty() && partial.isEmpty()) return value
        val layout = when (theme) {
            "system" -> R.layout.widget_system
            "transparent" -> R.layout.widget_transparent
            "compact" -> R.layout.widget_compact
            else -> R.layout.widget_dark
        }
        val views = RemoteViews(context.packageName, layout)
        views.setTextViewText(R.id.widget_value, visual.primary)
        views.setTextViewText(R.id.widget_sub, visual.secondary)
        views.setTextViewText(R.id.widget_voltage, visual.voltage)
        views.setTextViewText(R.id.widget_temperature, visual.temperature)
        views.setTextViewText(R.id.widget_level, visual.level)
        val icon = when (visual.icon) {
            WidgetChargeIcon.AC -> R.drawable.ic_widget_ac
            WidgetChargeIcon.WIRELESS -> R.drawable.ic_widget_wireless
            WidgetChargeIcon.DISCHARGING -> R.drawable.ic_widget_discharging
            WidgetChargeIcon.FULL -> R.drawable.ic_widget_full
            WidgetChargeIcon.IDLE -> R.drawable.ic_widget_idle
        }
        views.setImageViewResource(R.id.widget_charge_icon, icon)
        views.setContentDescription(R.id.widget_charge_icon, when (visual.icon) {
            WidgetChargeIcon.AC -> "AC charging"
            WidgetChargeIcon.WIRELESS -> "Wireless Qi charging"
            WidgetChargeIcon.DISCHARGING -> "Discharging"
            WidgetChargeIcon.FULL -> "Battery full"
            WidgetChargeIcon.IDLE -> "Not charging"
        })
        val background = when {
            showBorder && theme == "system" -> R.drawable.widget_bg_system
            !showBorder && theme == "system" -> R.drawable.widget_bg_system_borderless
            showBorder && theme == "transparent" -> R.drawable.widget_bg_transparent
            !showBorder && theme == "transparent" -> R.drawable.widget_bg_transparent_borderless
            showBorder && theme == "compact" -> R.drawable.widget_bg_compact
            !showBorder && theme == "compact" -> R.drawable.widget_bg_compact_borderless
            showBorder -> R.drawable.widget_bg_dark
            else -> R.drawable.widget_bg_dark_borderless
        }
        views.setInt(R.id.widget_root, "setBackgroundResource", background)
        // Contrast follows measured net battery flow, independent of plug type.
        // XML owns the glass background and icon assets; no bitmap composition.
        if (roles == null) {
            views.setTextColor(R.id.widget_value,
                context.getColor(if (visual.draining) R.color.chargewatt_discharging else R.color.chargewatt_charging))
        } else {
            views.setTextColor(R.id.widget_value, WidgetAppearancePolicy.flowColor(roles.darkTheme, visual.draining))
            // Static role assignments only on full replacement (including a
            // changed palette). Keep routine partial updates lean.
            if (full.isNotEmpty()) {
                views.setTextColor(R.id.widget_temperature, roles.onSurface)
                views.setTextColor(R.id.widget_level, roles.onSurface)
                views.setTextColor(R.id.widget_sub, roles.onSurface)
                views.setTextColor(R.id.widget_voltage, roles.primary)
            }
            val iconColor = when (visual.icon) {
                WidgetChargeIcon.DISCHARGING -> WidgetAppearancePolicy.flowColor(roles.darkTheme,true)
                WidgetChargeIcon.IDLE -> roles.onSurfaceVariant
                else -> WidgetAppearancePolicy.flowColor(roles.darkTheme,false)
            }
            views.setInt(R.id.widget_charge_icon, "setColorFilter", iconColor)
        }
        views.setContentDescription(R.id.widget_root, visual.description)
        val manager = AppWidgetManager.getInstance(context)
        // A click PendingIntent and cache commit are needed only after a successful host update.
        if (full.isNotEmpty()) {
            val open = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val pending = PendingIntent.getActivity(context, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            views.setOnClickPendingIntent(R.id.widget_root, pending)
            manager.updateAppWidget(full.toIntArray(), views)
            full.forEach { id -> lastFull[id] = now; fingerprints[id] = visual; themes[id] = styleKey }
        }
        if (partial.isNotEmpty()) {
            manager.partiallyUpdateAppWidget(partial.toIntArray(), views)
            partial.forEach { id -> fingerprints[id] = visual; themes[id] = styleKey }
        }
        return value
    }
}

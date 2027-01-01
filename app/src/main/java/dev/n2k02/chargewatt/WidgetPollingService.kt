package dev.n2k02.chargewatt

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground battery sampling for installed widgets only.
 * The saved 1–10 second interval drives each sample/update cycle while the screen
 * is on. Nobody can see a widget on a dark screen, so sampling pauses there. Android
 * controls scheduling during deep idle and may stop any service.
 */
class WidgetPollingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var polling: Job? = null
    private var pendingPowerRefresh: Job? = null
    private val sourceTracker = WidgetPowerStateTracker()
    private val screen = WidgetPollingActivityState.screenGate
    private var periodicCycles = 0L
    private val pace = RefreshPace()
    private var receiverRegistered = false

    // Unlike a manifest receiver, a dynamically registered receiver receives
    // ACTION_BATTERY_CHANGED while this process/service is alive.
    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_ON -> screen.set(true)
                Intent.ACTION_SCREEN_OFF -> screen.set(false)
                Intent.ACTION_WALLPAPER_CHANGED -> WidgetUpdater.invalidatePalette()
            }
            if (WidgetRunState.isPaused(applicationContext)) return
            when (intent.action) {
                Intent.ACTION_BATTERY_CHANGED -> {
                    BatterySampler.remember(intent)
                    val status = intent.getIntExtra(
                        BatteryManager.EXTRA_STATUS,
                        BatteryManager.BATTERY_STATUS_UNKNOWN
                    )
                    val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)
                    if (sourceTracker.changed(status, plugged)) {
                        Log.i(TAG, "Battery state changed: ${BatteryEventDiagnostics.describe(status, plugged)}")
                        requestPowerRefresh()
                    }
                }
                Intent.ACTION_POWER_CONNECTED, Intent.ACTION_POWER_DISCONNECTED -> {
                    Log.i(TAG, "Power event action=${intent.action}; ${BatterySampler.describeFreshSnapshot(applicationContext)}")
                    requestPowerRefresh()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED).apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_WALLPAPER_CHANGED)
        }
        // If registration fails we cannot observe a future wake; retain the
        // existing bounded polling fallback rather than waiting forever.
        screen.set(true)
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(batteryReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                registerReceiver(batteryReceiver, filter)
            }
            receiverRegistered = true
            // Without the receiver nothing could report the screen turning on again.
            screen.set(getSystemService(PowerManager::class.java)?.isInteractive != false)
        } catch (error: RuntimeException) {
            Log.w(TAG, "Live battery receiver registration failed", error)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Existing visible-widget sampling applies the new style on its normal
        // next update. Do not wake a stopped/screen-off sampler for colors.
        WidgetUpdater.invalidatePalette()
    }

    private fun hasActiveWidget(): Boolean =
        WidgetUpdater.widgetIds(this).isNotEmpty()

    private fun promoteToForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Battery widget updates",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Keeps ChargeWatt battery readings and its widget current."
                    setShowBadge(false)
                }
            )
        }
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(dev.n2k02.chargewatt.R.drawable.ic_stat_app)
            .setContentTitle("ChargeWatt is active")
            .setContentText("Updating battery readings at the saved interval")
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun requestPowerRefresh() {
        pendingPowerRefresh?.cancel()
        pendingPowerRefresh = scope.launch {
            // Android may send POWER_CONNECTED before the battery snapshot reflects
            // the actual source; the delayed second read catches that transition.
            delay(200L)
            if (!WidgetRunState.isPaused(applicationContext)) {
                try {
                    BatterySampler.clear()
                    WidgetUpdater.refresh(applicationContext, force = true)
                    delay(1_200L)
                    if (!WidgetRunState.isPaused(applicationContext)) {
                        BatterySampler.clear()
                        WidgetUpdater.refresh(applicationContext, force = true)
                    }
                } catch (error: Exception) {
                    Log.w(TAG, "Power-source widget refresh failed", error)
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (WidgetRunState.isPaused(this) || !hasActiveWidget()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        try {
            promoteToForeground()
        } catch (error: RuntimeException) {
            Log.e(TAG, "Unable to promote battery sampler to foreground", error)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        WidgetPollingActivityState.serviceRunning = true
        if (polling?.isActive != true) {
            polling = scope.launch {
                while (isActive) {
                    val woke = screen.awaitOn { gate ->
                        Log.i(TAG, "BG_GATE_WAIT screen=${gate.screenOn} activity=${gate.activityResumed} cycles=$periodicCycles")
                    }
                    if (woke) Log.i(TAG, "BG_GATE_RESUMED cycles=$periodicCycles")
                    if (!screen.maySample) continue
                    if (WidgetRunState.isPaused(applicationContext) ||
                        WidgetUpdater.widgetIds(applicationContext).isEmpty()) {
                        stopSelf()
                        break
                    }
                    var sample: BatteryReading? = null
                    // Activity already polls while resumed; avoid duplicate work.
                    if (!WidgetPollingActivityState.resumed && screen.maySample) {
                        periodicCycles++
                        try {
                            if (woke) BatterySampler.clear()
                            sample = WidgetUpdater.refresh(applicationContext, force = woke)
                            sample?.let { ChargeInsights.observe(applicationContext, it) }
                        } catch (error: Exception) {
                            Log.w(TAG, "Background widget sample failed", error)
                        }
                    }
                    val saved = ChargeWattSettings.interval(applicationContext)
                    screen.sleep(pace.next(saved, ChargeWattSettings.automaticRefresh(applicationContext),
                        ChargeInsights.batterySaver(applicationContext), sample) * 1000L)
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        WidgetPollingActivityState.serviceRunning = false
        if (receiverRegistered) {
            try {
                unregisterReceiver(batteryReceiver)
            } catch (error: RuntimeException) {
                Log.w(TAG, "Battery receiver cleanup failed", error)
            }
            receiverRegistered = false
        }
        scope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        polling = null
        pendingPowerRefresh = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "ChargeWattPolling"
        private const val CHANNEL_ID = "chargewatt_widget_updates"
        private const val NOTIFICATION_ID = 4001

        /** Start from a visible Activity or an explicit widget lifecycle event. */
        fun startIfNeeded(context: Context) {
            val app = context.applicationContext
            if (WidgetRunState.isPaused(app) || WidgetUpdater.widgetIds(app).isEmpty()) return
            try {
                app.startForegroundService(Intent(app, WidgetPollingService::class.java))
            } catch (error: RuntimeException) {
                Log.w(TAG, "Foreground battery service start unavailable", error)
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, WidgetPollingService::class.java))
            } catch (error: RuntimeException) {
                Log.w(TAG, "Background service stop failed", error)
            }
        }
    }
}

/** Changes to charge status or the raw source flag justify a forced widget update. */
internal class WidgetPowerStateTracker {
    private var lastStatus: Int? = null
    private var lastPlugged: Int? = null

    fun changed(status: Int, plugged: Int): Boolean {
        if (lastStatus == status && lastPlugged == plugged) return false
        lastStatus = status
        lastPlugged = plugged
        return true
    }
}

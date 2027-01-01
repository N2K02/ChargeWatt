package dev.n2k02.chargewatt

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Prevent battery/CPU regressions in future refactors. */
class PerformanceContractTest {
    private fun read(path: String): String {
        val options = listOf(File("src/main/$path"), File("app/src/main/$path"))
        val file = options.firstOrNull { it.isFile } ?: error("Cannot find source $path")
        return file.readText()
    }
    @Test fun foregroundServiceDeclaresSpecialUseWithoutRequestingNotificationPermission() {
        val manifest = read("AndroidManifest.xml")
        assertTrue(manifest.contains("android.permission.FOREGROUND_SERVICE"))
        assertTrue(manifest.contains("android.permission.FOREGROUND_SERVICE_SPECIAL_USE"))
        assertTrue(manifest.contains("android.permission.POST_NOTIFICATIONS\" tools:node=\"remove\""))
        assertTrue(manifest.contains("moe.shizuku.manager.permission.API_V23\" tools:node=\"remove\""))
        assertFalse(manifest.contains("android:name=\"rikka.shizuku.ShizukuProvider\""))
        assertFalse(manifest.contains("WAKE_LOCK"))
        assertTrue(manifest.contains("android:foregroundServiceType=\"specialUse\""))
        assertTrue(manifest.contains("PROPERTY_SPECIAL_USE_FGS_SUBTYPE"))
    }
    @Test fun powerReceiverLogsRawWirelessQiExtrasAndFreshSnapshots() {
        val receiver = read("java/dev/n2k02/chargewatt/PowerConnectionReceiver.kt")
        assertTrue(receiver.contains("BatterySampler.describeFreshSnapshot(appContext)"))
        assertTrue(receiver.contains("Power refresh attempt="))
        assertTrue(receiver.contains("BatterySampler.clear()"))
    }

    @Test fun powerEventsOnlyWakeOnConnectionChanges() {
        val manifest = read("AndroidManifest.xml")
        assertTrue(manifest.contains("ACTION_POWER_CONNECTED"))
        assertTrue(manifest.contains("ACTION_POWER_DISCONNECTED"))
        val powerReceiver = manifest.substringAfter("android:name=\".PowerConnectionReceiver\"").substringBefore("</receiver>")
        assertFalse(powerReceiver.contains("BOOT_COMPLETED"))
    }
    @Test fun foregroundPollingUsesSavedIntervalAndStopsOnQuit() {
        val service = read("java/dev/n2k02/chargewatt/WidgetPollingService.kt")
        val activity = read("java/dev/n2k02/chargewatt/MainActivity.kt")
        assertTrue(service.contains("class WidgetPollingService : Service()"))
        assertTrue(service.contains("START_STICKY"))
        assertTrue(service.contains("WidgetRunState.isPaused"))
        assertTrue(service.contains("WidgetUpdater.widgetIds"))
        assertTrue(service.contains("WidgetPollingActivityState.resumed"))
        assertTrue(service.contains("BatteryEventDiagnostics.describe"))
        assertTrue(service.contains("sourceTracker.changed(status, plugged)"))
        assertTrue(service.contains("ChargeWattSettings.interval"))
        assertTrue(service.contains("scope.cancel()"))
        assertTrue(service.contains("startForeground("))
        assertTrue(service.contains("NotificationManager"))
        assertTrue(service.contains("pace.next(saved, ChargeWattSettings.automaticRefresh(applicationContext)"))
        assertTrue(service.contains("val saved = ChargeWattSettings.interval(applicationContext)"))
        assertTrue(service.contains("stopForeground(STOP_FOREGROUND_REMOVE)"))
        assertTrue(activity.contains("WidgetPollingService.startIfNeeded(this)"))
        assertTrue(activity.contains("WidgetPollingService.stop(this)"))
        assertTrue(activity.contains("WidgetPollingActivityState.resumed = false"))
        val provider = read("java/dev/n2k02/chargewatt/WidgetReceiver.kt")
        assertTrue(provider.contains("WidgetPollingService.startIfNeeded(context)"))
    }
    @Test fun widgetCodeAvoidsOneHertzDiskWritesAndAlwaysOnJobs() {
        val widget = read("java/dev/n2k02/chargewatt/WidgetReceiver.kt")
        assertFalse(widget.contains("widget_cache"))
        assertTrue(widget.contains("mutableMapOf<Int, String>()"))
        assertTrue(widget.contains("partiallyUpdateAppWidget"))
        assertTrue(widget.contains("15, TimeUnit.MINUTES"))
        assertTrue(widget.contains("if (WidgetRunState.isPaused(context)) return"))
        assertTrue(widget.contains("if (ids.isEmpty()) return"))
    }
    @Test fun samplingAndRenderingRespectActivityLifecycle() {
        val activity = read("java/dev/n2k02/chargewatt/MainActivity.kt")
        assertTrue(activity.contains("repeatOnLifecycle(Lifecycle.State.RESUMED)"))
        assertTrue(activity.contains("withContext(Dispatchers.IO)"))
        assertTrue(activity.contains("BatterySampler.remember"))
        assertTrue(activity.contains("BatterySampler.clear()"))
        assertTrue(activity.contains("WidgetRunState.setPaused(this, true)"))
    }
    @Test fun startupIsIndependentOfWidgetScheduler() {
        val activity = read("java/dev/n2k02/chargewatt/MainActivity.kt")
        val startup = activity.substringAfter("override fun onCreate").substringBefore("lifecycleScope.launch")
        assertFalse(startup.contains("WidgetUpdater.scheduleFallback(this)"))
        assertTrue(startup.contains("Log.e(TAG, \"Dashboard composition startup failed\""))
        assertTrue(activity.contains("catch (cancelled: CancellationException)"))
        assertTrue(activity.contains("Battery polling or widget update failed"))
        assertTrue(activity.contains("Battery observer registration failed"))
        assertTrue(activity.contains("batteryReceiverRegistered"))
        val provider = read("java/dev/n2k02/chargewatt/WidgetReceiver.kt")
        assertTrue(provider.contains("Widget enable failed"))
        assertTrue(provider.contains("Widget update failed"))
    }
    @Test fun releaseWorkManagerConstructorIsKept() {
        val rules = File("proguard-rules.pro").readText()
        assertTrue(rules.contains("-keep class androidx.work.impl.WorkDatabase_Impl"))
        assertTrue(rules.contains("public <init>();"))
        assertTrue(rules.contains("-keep class * extends androidx.room.RoomDatabase"))
        val workflow = File("../.github/workflows/build.yml").readText()
        assertTrue(workflow.contains("verify_release_workmanager.py"))
        assertTrue(workflow.contains("app-release-unsigned.apk"))
        assertTrue(workflow.contains("script: bash scripts/verify_startup_emulator.sh"))
    }
    @Test fun mRadioHeaderAndNavigationRespectSystemBars() {
        val ui = read("java/dev/n2k02/chargewatt/MainActivity.kt")
        assertTrue(ui.contains("enableEdgeToEdge()"))
        assertTrue(ui.contains(".statusBarsPadding()"))
        assertTrue(ui.contains("navigationBarsPadding()"))
        assertTrue(ui.contains("onClick = { page = \"Settings\" }"))
        assertTrue(ui.contains("BackHandler(enabled = page != \"Home\")"))
        assertTrue(ui.contains("N2K02SettingsGroup(title = \"General\")"))
        assertTrue(ui.contains("N2K02SettingsGroup(title = \"App\")"))
        assertTrue(ui.contains("N2K02SettingsToggleRow(title = \"Widget border\""))
        assertTrue(ui.contains("N2K02SettingsToggleRow(title = \"Automatic refresh\""))
        assertTrue(ui.contains("N2K02SettingsRow("))
        assertFalse(ui.contains("page = \"Logs\""))
        assertFalse(ui.contains("\"Logs\" ->"))
        assertFalse(ui.contains("ChargingEventLog"))
        assertFalse(ui.contains("SettingsItem("))
    }
    @Test fun sharedExpressiveThemeAndRealUpdaterAreRequired() {
        val activity = read("java/dev/n2k02/chargewatt/MainActivity.kt")
        assertTrue(activity.contains("N2K02Theme {"))
        assertTrue(activity.contains("N2K02UpdateScreen("))
        assertTrue(activity.contains("N2K02UpdateBadge("))
        assertTrue(activity.contains("N2K02UpdateBadgedIcon("))
        assertFalse(activity.contains("darkColorScheme("))
        assertFalse(activity.contains("Open GitHub releases"))
        val updater = read("java/dev/n2k02/chargewatt/ChargeWattUpdater.kt")
        assertTrue(updater.contains("UpdaterController("))
        assertTrue(!updater.contains("PublishedUpdateSource("))
        assertTrue(updater.contains("N2K02/ChargeWatt"))
        assertTrue(updater.contains("onHostResume(activity, installGuard)"))
    }
    @Test fun bothDashboardsShareResponsiveThemeWithoutDuplicateHeaders() {
        val activity = read("java/dev/n2k02/chargewatt/MainActivity.kt")
        val ui = read("java/dev/n2k02/chargewatt/BatteryDashboard.kt")
        assertTrue(activity.contains("HomeDashboard("))
        assertTrue(activity.contains("BatteryDetailsDashboard("))
        assertTrue(ui.contains("ChargeWattHero("))
        assertTrue(ui.contains("N2K02DashboardSectionHeader(\"Electrical\""))
        assertTrue(ui.contains("N2K02DashboardSectionHeader(\"Battery information\""))
        assertTrue(activity.contains("N2K02DashboardTheme(coolDarkPalette = true)"))
        assertTrue(ui.contains("N2K02DashboardMetricGrid("))
        assertTrue(ui.contains("LocalDensity.current.fontScale >= 1.3f"))
        assertFalse(ui.contains("Brush.linearGradient"))
        assertFalse(ui.substringAfter("internal fun BatteryDetailsDashboard").contains("ChargeWattHero("))
        assertFalse(ui.contains("NavigationBar("))
        assertFalse(ui.contains("ChargingEventLog"))
        val widget = read("java/dev/n2k02/chargewatt/WidgetReceiver.kt")
        assertTrue(widget.contains("WidgetTextPolicy.secondary(value, unit)"))
        assertTrue(widget.contains("R.color.chargewatt_charging"))
        assertTrue(widget.contains("R.color.chargewatt_discharging"))
    }
    @Test fun widgetIsFixedOneByOne() {
        val provider = read("res/xml/chargewatt_widget_info.xml")
        assertTrue(provider.contains("android:targetCellWidth=\"1\""))
        assertTrue(provider.contains("android:targetCellHeight=\"1\""))
        assertTrue(provider.contains("android:resizeMode=\"none\""))
    }

    @Test fun sharedDashboardUsesVerifiedThemeArtifact() {
        val gradle = listOf(File("app/build.gradle.kts"), File("build.gradle.kts"))
            .first { it.isFile }.readText()
        assertTrue(gradle.contains("0.1.0-exp-bbf520932885"))
        assertTrue(gradle.contains("strictly(themeVersion)"))
        assertTrue(gradle.contains("dcb9757972cdc9c35683446157456371b9269a3ceb307e1c4f830e2b3878b812"))
        assertTrue(gradle.contains("Triple(\"theme\", themeVersion, verifiedThemeSha256)"))
    }
    @Test fun darkDashboardReservesStateColorForBadgeAndKeepsSystemLight() {
        val dashboard = read("java/dev/n2k02/chargewatt/BatteryDashboard.kt")
        val activity = read("java/dev/n2k02/chargewatt/MainActivity.kt")
        assertTrue(dashboard.contains("val neutralDark = MaterialTheme.colorScheme.background.luminance() < 0.5f"))
        assertTrue(dashboard.contains("val ringColor = if (neutralDark) MaterialTheme.colorScheme.primary else accent"))
        assertTrue(dashboard.contains("val readingColor = if (neutralDark) MaterialTheme.colorScheme.onSurface else accent"))
        assertTrue(dashboard.contains("statusTone = tone"))
        assertTrue(activity.contains("NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 0.dp)"))
        assertTrue(activity.contains("indicatorColor = MaterialTheme.colorScheme.secondaryContainer"))
    }
}

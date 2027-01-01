package dev.n2k02.chargewatt

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Regression guards for widget-only foreground battery monitoring. */
class ChargeWattWidgetForegroundServiceContractTest {
    private fun file(path: String): String {
        val options = listOf(File("src/main/$path"), File("app/src/main/$path"))
        return options.first { it.isFile }.readText()
    }

    @Test fun foregroundServiceRunsOnlyForInstalledWidgets() {
        val manifest = file("AndroidManifest.xml")
        val polling = file("java/dev/n2k02/chargewatt/WidgetPollingService.kt")
        val widget = file("java/dev/n2k02/chargewatt/WidgetReceiver.kt")
        val updater = widget.substringAfter("object WidgetUpdater")
        assertTrue(manifest.contains("android.permission.FOREGROUND_SERVICE"))
        assertTrue(manifest.contains("FOREGROUND_SERVICE_SPECIAL_USE"))
        assertTrue(manifest.contains("foregroundServiceType"))
        assertTrue(manifest.contains("specialUse"))
        assertFalse(manifest.contains("SYSTEM_ALERT_WINDOW"))
        assertTrue(manifest.contains("android.permission.POST_NOTIFICATIONS\" tools:node=\"remove\""))
        assertTrue(manifest.contains("moe.shizuku.manager.permission.API_V23\" tools:node=\"remove\""))
        assertFalse(manifest.contains("android:name=\"rikka.shizuku.ShizukuProvider\""))
        assertTrue(polling.contains("return START_STICKY"))
        assertTrue(polling.contains("stopForeground(STOP_FOREGROUND_REMOVE)"))
        assertTrue(polling.contains("hasActiveWidget()"))
        assertTrue(polling.contains("WidgetUpdater.widgetIds(app).isEmpty()")) 
        assertTrue(polling.contains("WidgetUpdater.widgetIds(this).isNotEmpty()"))
        assertTrue(widget.contains("WidgetPollingService.startIfNeeded(context)"))
        assertTrue(widget.contains("WidgetPollingService.stop(context)"))
        assertTrue(widget.contains("if (WidgetUpdater.widgetIds(context).isEmpty())"))
        assertFalse(polling.contains("ChargeOverlay"))
        assertFalse(updater.contains("ChargeOverlay"))
    }

    @Test fun floatingMeterAndOverlayPermissionAreRemovedAndQuitStopsService() {
        val ui = file("java/dev/n2k02/chargewatt/MainActivity.kt")
        val settings = file("java/dev/n2k02/chargewatt/BatteryReading.kt")
        val manifest = file("AndroidManifest.xml")
        assertFalse(ui.contains("Floating meter"))
        assertFalse(ui.contains("ACTION_MANAGE_OVERLAY_PERMISSION"))
        assertFalse(ui.contains("ChargeOverlay"))
        assertFalse(settings.contains("floating_overlay_enabled"))
        assertFalse(manifest.contains("SYSTEM_ALERT_WINDOW"))
        assertTrue(ui.contains("WidgetPollingService.stop(this)"))
        assertTrue(ui.contains("WidgetRunState.setPaused(this, true)"))
    }

    @Test fun usbTransitionsAlwaysSampleFreshBatteryState() {
        val battery = file("java/dev/n2k02/chargewatt/BatteryReading.kt")
        val widget = file("java/dev/n2k02/chargewatt/WidgetReceiver.kt")
        val receiver = file("java/dev/n2k02/chargewatt/PowerConnectionReceiver.kt")
        assertTrue(battery.contains("freshSnapshot: Boolean = false"))
        assertTrue(battery.contains("if (freshSnapshot)"))
        assertTrue(widget.contains("freshSnapshot = force"))
        assertTrue(receiver.contains("Intent.ACTION_POWER_CONNECTED") ||
            file("AndroidManifest.xml").contains("ACTION_POWER_CONNECTED"))
        assertTrue(receiver.contains("BatterySampler.clear()"))
        assertTrue(receiver.contains("Thread.sleep(1_500L)"))
    }

    @Test fun widgetChargingTypeUsesAnIconInsteadOfABadge() {
        for (theme in listOf("dark", "transparent", "compact")) {
            val file = listOf(
                File("src/main/res/layout/widget_$theme.xml"),
                File("app/src/main/res/layout/widget_$theme.xml")
            ).first { it.isFile }
            val xml = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            val nodes = xml.getElementsByTagName("ImageView")
            val icon = (0 until nodes.length).map { nodes.item(it) }
                .first { it.attributes.getNamedItem("android:id")?.nodeValue?.endsWith("/widget_charge_icon") == true }
            assertNotNull(icon)
        }
        val widget = file("java/dev/n2k02/chargewatt/WidgetReceiver.kt")
        assertTrue(widget.contains("views.setImageViewResource(R.id.widget_charge_icon"))
        assertTrue(widget.contains("WidgetChargeIcon.WIRELESS"))
        assertTrue(widget.contains("WidgetChargeIcon.DISCHARGING"))
        assertFalse(widget.contains("setTextViewText(R.id.widget_status"))
        assertFalse(widget.contains("value.source == PowerSource.WIRELESS) R.color.chargewatt_purple"))
    }
}

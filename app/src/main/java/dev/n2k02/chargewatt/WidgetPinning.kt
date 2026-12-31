package dev.n2k02.chargewatt

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.util.Log

/** Asks the launcher to place the widget. The launcher shows its own confirmation. */
internal object WidgetPinning {
    fun shouldOffer(widgets: Int, launcherSupports: Boolean): Boolean = widgets == 0 && launcherSupports

    fun offered(context: Context): Boolean {
        if (WidgetUpdater.widgetIds(context).isNotEmpty()) return false
        return shouldOffer(0, AppWidgetManager.getInstance(context).isRequestPinAppWidgetSupported)
    }

    fun request(context: Context) {
        try {
            AppWidgetManager.getInstance(context).requestPinAppWidget(
                ComponentName(context, ChargeWattWidget::class.java), null, null)
        } catch (error: RuntimeException) {
            Log.w("chargeWatt", "The launcher refused the widget request", error)
        }
    }
}

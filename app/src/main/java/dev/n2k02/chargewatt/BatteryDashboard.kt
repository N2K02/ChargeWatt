package dev.n2k02.chargewatt

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Power
import androidx.compose.material.icons.rounded.Recycling
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import dev.n2k02.theme.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private fun batteryTone(reading: BatteryReading?) = when {
    reading == null -> N2K02DashboardTone.NEUTRAL
    reading.mode == ChargeMode.DISCHARGING || (reading.currentMa ?: 0.0) < 0.0 -> N2K02DashboardTone.WARN
    reading.mode == ChargeMode.CHARGING || reading.mode == ChargeMode.FULL -> N2K02DashboardTone.GOOD
    else -> N2K02DashboardTone.NEUTRAL
}

@Composable
internal fun ChargeWattHero(reading: BatteryReading?, unit: String, modifier: Modifier = Modifier) {
    val tone = batteryTone(reading)
    val accent = tone.uiAccent
    val neutralDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    // State remains visible in the small header badge; large readings and battery
    // ring are neutral in dark mode instead of filling the dashboard with accent.
    val ringColor = if (neutralDark) MaterialTheme.colorScheme.primary else accent
    val readingColor = if (neutralDark) MaterialTheme.colorScheme.onSurface else accent
    val primary = if (unit == "mA") reading?.signedCurrent ?: "— mA"
        else reading?.signedWatts ?: "— W"
    val secondary = if (unit == "mA") reading?.signedWatts ?: "— W"
        else reading?.signedCurrent ?: "— mA"
    N2K02DashboardPanel(modifier = modifier.fillMaxWidth()) {
        N2K02DashboardSectionHeader(
            title = "Battery", icon = Icons.Rounded.BatteryFull, tone = tone,
            status = reading?.statusText ?: "Reading battery…", statusTone = tone
        )
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val stack = maxWidth < 300.dp || LocalDensity.current.fontScale >= 1.3f
            val indicator: @Composable () -> Unit = {
                Box(Modifier.size(118.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        progress = { (reading?.level ?: 0).coerceIn(0, 100) / 100f },
                        modifier = Modifier.fillMaxSize(), strokeWidth = 10.dp,
                        color = ringColor, trackColor = MaterialTheme.colorScheme.outlineVariant
                    )
                    Text(reading?.levelText ?: "—%", style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold)
                }
            }
            val values: @Composable () -> Unit = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(primary, style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold, color = readingColor)
                    Text(secondary, style = MaterialTheme.typography.titleMedium)
                    Text(reading?.voltageText ?: "— V", style = MaterialTheme.typography.titleMedium)
                    (reading?.timeToFullText ?: reading?.timeLeftText)?.let {
                        Text(it, style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (stack) {
                Column(horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)) { indicator(); values() }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    indicator()
                    Box(Modifier.weight(1f)) { values() }
                }
            }
        }
    }
}

@Composable
internal fun HomeDashboard(
    reading: BatteryReading?, unit: String, interval: Int, automatic: Boolean, insight: String?,
    onDetails: () -> Unit
) {
    ChargeWattHero(reading, unit)
    insight?.let { InsightCard(it) }
    AddWidgetCard()
    N2K02DashboardPanel {
        N2K02DashboardSectionHeader("Battery information", Icons.Rounded.Info)
        N2K02DashboardMetricGrid(listOf(
            N2K02DashboardMetricItem("Temperature", reading?.tempText ?: "— °C", Icons.Rounded.Thermostat),
            N2K02DashboardMetricItem("Health", reading?.health ?: "Unknown", Icons.Rounded.FavoriteBorder),
            N2K02DashboardMetricItem("Power source", reading?.powerSourceText ?: "Unavailable", Icons.Rounded.Power),
            N2K02DashboardMetricItem("Cycle count", reading?.cycleCount?.toString() ?: "Unavailable", Icons.Rounded.Recycling)
        ))
    }
    Surface(
        onClick = onDetails,
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            Modifier.padding(horizontal = 18.dp, vertical = 17.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(Icons.Rounded.Info, contentDescription = null,
                tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(23.dp))
            Text("Battery details", style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            Icon(Icons.Rounded.ChevronRight, contentDescription = "Open battery details")
        }
    }
    Text(
        "Updates every " + (if (interval == 1) "second" else "$interval seconds") +
            (if (automatic) " while readings change, slower when they are steady." else ".") +
            " The widget pauses while the screen is off.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)
    )
}

/** The widget is the point of the app, so a phone without one gets a one-tap way to place it. */
@Composable
private fun AddWidgetCard() {
    val context = LocalContext.current
    var offer by remember { mutableStateOf(WidgetPinning.offered(context)) }
    // Widget-provider changes and Activity resumes are enough. Avoid asking
    // the launcher whether it supports pinning every second while Home is open.
    LaunchedEffect(Unit) {
        val resumed = WidgetPollingActivityState.screenGate.changes
            .map { it.activityResumed }.distinctUntilChanged()
        combine(WidgetUpdater.inventoryRevision, resumed) { _, visible -> visible }
            .collect { visible -> if (visible) offer = WidgetPinning.offered(context) }
    }
    if (!offer) return
    N2K02DashboardPanel {
        N2K02DashboardSectionHeader(
            title = "See these readings on your Home screen", icon = Icons.Rounded.Widgets
        )
        N2K02DashboardAction(text = "Add widget", onClick = { WidgetPinning.request(context) })
    }
}

@Composable
private fun InsightCard(text: String) {
    N2K02DashboardPanel {
        N2K02DashboardSectionHeader("Battery insight", Icons.Rounded.AutoAwesome,
            tone = N2K02DashboardTone.WARN, subtitle = text)
    }
}

@Composable
internal fun BatteryDetailsDashboard(reading: BatteryReading?, unit: String) {
    N2K02DashboardPanel {
        N2K02DashboardSectionHeader("Battery status", Icons.Rounded.BatteryFull,
            tone = batteryTone(reading), status = reading?.statusText ?: "Reading battery…")
        N2K02DashboardMetricGrid(listOf(
            N2K02DashboardMetricItem("Battery level", reading?.levelText ?: "—%", Icons.Rounded.BatteryFull),
            N2K02DashboardMetricItem("Time to full", reading?.timeToFullValue ?: "Unavailable", Icons.Rounded.Schedule)
        ))
        reading?.timeLeftText?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    }
    N2K02DashboardPanel {
        N2K02DashboardSectionHeader("Electrical", Icons.Rounded.Bolt)
        val current = N2K02DashboardMetricItem("Battery current", reading?.signedCurrent ?: "— mA", Icons.Rounded.ShowChart)
        val power = N2K02DashboardMetricItem("Battery-side power", reading?.signedWatts ?: "— W", Icons.Rounded.Bolt)
        N2K02DashboardMetricGrid(
            (if (unit == "mA") listOf(current, power) else listOf(power, current)) + listOf(
                N2K02DashboardMetricItem("Voltage", reading?.voltageText ?: "— V", Icons.Rounded.WaterDrop),
                N2K02DashboardMetricItem("Temperature", reading?.tempText ?: "— °C", Icons.Rounded.Thermostat)
            )
        )
    }
    N2K02DashboardPanel {
        N2K02DashboardSectionHeader("Battery information", Icons.Rounded.Info)
        N2K02DashboardMetricGrid(listOf(
            N2K02DashboardMetricItem("Power source", reading?.powerSourceText ?: "Unavailable", Icons.Rounded.Power),
            N2K02DashboardMetricItem("Health", reading?.health ?: "Unknown", Icons.Rounded.FavoriteBorder),
            N2K02DashboardMetricItem("Cycle count", reading?.cycleCount?.toString() ?: "Unavailable", Icons.Rounded.Recycling)
        ))
    }
    Text(
        "Device-reported battery-side measurements; not charger or wall-adapter input power. chargeWatt learns your usual charging speed on this phone only.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 5.dp, vertical = 6.dp)
    )
}

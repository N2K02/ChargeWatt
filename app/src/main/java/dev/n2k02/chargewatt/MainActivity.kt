package dev.n2k02.chargewatt

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.util.Log
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import dev.n2k02.theme.N2K02Theme
import dev.n2k02.theme.N2K02DashboardTheme
import dev.n2k02.theme.N2K02DashboardPanel
import dev.n2k02.updater.N2K02UpdateBadge
import dev.n2k02.updater.N2K02UpdateBadgedIcon
import dev.n2k02.updater.N2K02UpdateScreen
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    companion object { private const val TAG = "ChargeWattStartup" }
    private val latest = mutableStateOf<BatteryReading?>(null)
    private val insight = mutableStateOf<String?>(null)
    private val pace = RefreshPace()
    private var batteryReceiverRegistered = false
    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            BatterySampler.remember(intent)
        }
    }
    override fun onResume() {
        super.onResume()
        WidgetPollingActivityState.resumed = true
        ChargeWattUpdater.onResume(this)
    }
    override fun onPause() {
        WidgetPollingActivityState.resumed = false
        super.onPause()
    }
    override fun onStart() {
        super.onStart()
        // Start while the Activity is visible so Android permits foreground promotion.
        WidgetPollingService.startIfNeeded(this)
        // Sticky battery broadcasts are best effort. Registration failure must
        // not terminate the Activity; the sampler can query a snapshot instead.
        try {
            val sticky = registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            batteryReceiverRegistered = true
            BatterySampler.remember(sticky)
            Log.i(TAG, "Battery observer registered")
        } catch (e: RuntimeException) {
            batteryReceiverRegistered = false
            Log.e(TAG, "Battery observer registration failed", e)
        }
    }
    override fun onStop() {
        if (batteryReceiverRegistered) {
            try {
                unregisterReceiver(batteryReceiver)
            } catch (e: RuntimeException) {
                Log.w(TAG, "Battery observer cleanup failed", e)
            } finally {
                batteryReceiverRegistered = false
            }
        }
        BatterySampler.clear()
        super.onStop()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ChargeWattSettings.removeLegacyEvents(this)
        ChargeWattUpdater.init(this)
        Log.i(TAG, "onCreate: restoring dashboard")
        // WorkManager is registered when the widget is enabled/onUpdate. There
        // is no reason to touch OS scheduling on an ordinary app launch.
        WidgetRunState.setPaused(this, false)
        try {
            setContent {
              N2K02Theme {
              N2K02DashboardTheme(coolDarkPalette = true) {
                ChargeWattScreen(
                reading = latest.value,
                insight = insight.value,
                onRefresh = {
                    try {
                        WidgetUpdater.refresh(this, force = true)
                    } catch (e: RuntimeException) {
                        Log.e(TAG, "Manual widget refresh failed", e)
                    }
                },
                onQuit = {
                    WidgetRunState.setPaused(this, true)
                    WidgetPollingService.stop(this)
                    try {
                        WidgetUpdater.cancelFallback(this)
                    } catch (e: RuntimeException) {
                        Log.e(TAG, "Widget work cancellation failed during Quit", e)
                    }
                    WidgetUpdater.clearAll()
                    ChargeWattUpdater.controller.cancel()
                    finishAndRemoveTask()
                },
            )
              }
              }
            }
        } catch (e: RuntimeException) {
            Log.e(TAG, "Dashboard composition startup failed", e)
            // Do not strand the user in a force-close loop if the initial
            // Compose host itself fails. A native message needs no Compose.
            setContentView(TextView(this).apply {
                text = "chargeWatt could not initialize its dashboard. Check ChargeWattStartup in Android logs."
                textSize = 17f
                setPadding(32, 56, 32, 32)
            })
            return
        }
        Log.i(TAG, "Dashboard host initialized")
        lifecycleScope.launch {
            var previousFailure: String? = null
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (isActive) {
                    try {
                    // Battery current is queried off the UI thread; battery state
                    // and voltage are cached from a single dynamic broadcast receiver.
                    val reading = withContext(Dispatchers.IO) {
                        val sample = BatterySampler.read(applicationContext, includeChargeTime = true)
                        // RemoteViews IPC + event-only persistence must not block
                        // Compose/main thread at the 1-second default cadence.
                        WidgetUpdater.refresh(applicationContext, sample)
                        insight.value = insightFor(sample, ChargeInsights.observe(applicationContext, sample))
                        sample
                    }
                    if (latest.value?.sameContent(reading) != true) latest.value = reading
                    previousFailure = null
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        // One hardware-service failure must not kill the app or
                        // produce a logcat storm every second.
                        val failure = error.javaClass.name + ":" + error.message
                        if (failure != previousFailure) {
                            Log.e(TAG, "Battery polling or widget update failed", error)
                            previousFailure = failure
                        }
                    }
                    delay(pace.next(ChargeWattSettings.interval(this@MainActivity),
                        ChargeWattSettings.automaticRefresh(this@MainActivity),
                        ChargeInsights.batterySaver(this@MainActivity), latest.value) * 1000L)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChargeWattScreen(
    reading: BatteryReading?,
    insight: String?,
    onRefresh: () -> Unit,
    onQuit: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var page by rememberSaveable { mutableStateOf("Home") }
    BackHandler(enabled = page != "Home") {
        page = if (page == "Settings") "Home" else "Settings"
    }
    var interval by remember { mutableIntStateOf(ChargeWattSettings.interval(context)) }
    var automatic by remember { mutableStateOf(ChargeWattSettings.automaticRefresh(context)) }
    var theme by remember { mutableStateOf(ChargeWattSettings.theme(context)) }
    var unit by remember { mutableStateOf(ChargeWattSettings.unit(context)) }
    var startOnBoot by remember { mutableStateOf(ChargeWattSettings.startOnBoot(context)) }
    var showBorder by remember { mutableStateOf(ChargeWattSettings.showBorder(context)) }

    val updaterStatus by ChargeWattUpdater.controller.status.collectAsState()
    val experimentalEnabled by ChargeWattUpdater.experimentalEnabled.collectAsState()
    val navigationColors = NavigationBarItemDefaults.colors(
        selectedIconColor = MaterialTheme.colorScheme.primary,
        selectedTextColor = MaterialTheme.colorScheme.primary,
        indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = .17f)
    )
    // Same shared Material 3 Expressive theme as mRadio (setContent wrapper).
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                // Single app-owned header on every screen, exactly like mRadio.
                Surface(color = MaterialTheme.colorScheme.surface) {
                    Row(
                        modifier = Modifier.fillMaxWidth().statusBarsPadding()
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(
                                when (page) {
                                    "Settings" -> Icons.Default.Settings
                                    "Widget" -> Icons.Default.Tune
                                    "Details" -> Icons.Default.Info
                                    "Startup" -> Icons.Default.RestartAlt
                                    "Updates" -> Icons.Default.SystemUpdate
                                    else -> Icons.Default.Home
                                },
                                contentDescription = null, tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp)
                            )
                            Text(
                                when (page) {
                                    "Widget" -> "Widget display"
                                    "Details" -> "Battery details"
                                    "Startup" -> "Start on boot"
                                    "Updates" -> "About & updates"
                                    else -> page
                                },
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            AndroidView(
                                factory = { ctx ->
                                    android.widget.ImageView(ctx).apply {
                                        setImageDrawable(ctx.packageManager.getApplicationIcon(ctx.packageName))
                                        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                                    }
                                },
                                modifier = Modifier.size(28.dp)
                            )
                            Text("chargeWatt", style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            },
            bottomBar = {
                Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.navigationBarsPadding()) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                        NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                    NavigationBarItem(
                        selected = page == "Home",
                        onClick = { page = "Home" },
                        icon = { Icon(Icons.Default.Home, contentDescription = null) },
                        label = { Text("Home") },
                        colors = navigationColors
                    )
                    NavigationBarItem(
                        selected = page != "Home",
                        onClick = { page = "Settings" },
                        icon = {
                            N2K02UpdateBadgedIcon(updaterStatus) {
                                Icon(Icons.Default.Settings, contentDescription = "Settings")
                            }
                        },
                        label = { Text("Settings") },
                        colors = navigationColors
                    )
                    NavigationBarItem(
                        selected = false, onClick = onQuit,
                        icon = { Icon(Icons.Rounded.PowerSettingsNew, contentDescription = "Quit chargeWatt") },
                        label = { Text("Quit") }
                    )
                        }
                    }
                }
            },
        ) { pad ->
            Column(
                Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when (page) {
                    "Home" -> {
                        HomeDashboard(reading = reading, unit = unit,
                            interval = interval, automatic = automatic, insight = insight, onDetails = { page = "Details" })
                    }
                    "Settings" -> {
                        SettingsMenuRow(
                            "Widget display", "Theme, border, power units and refresh interval",
                            Icons.Default.Tune
                        ) { page = "Widget" }
                        SettingsMenuRow(
                            "Start on boot", if (startOnBoot) "Widget service starts after phone restart" else "Start the widget service manually after restart",
                            Icons.Default.RestartAlt,
                        ) { page = "Startup" }
                        SettingsMenuRow(
                            "Battery details", "Current, voltage, health and cycle count",
                            Icons.Default.Info
                        ) { page = "Details" }
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                        SettingsMenuRow(
                            "About & updates", "App version and update checks",
                            Icons.Default.SystemUpdate,
                            trailing = { N2K02UpdateBadge(updaterStatus) },
                        ) { page = "Updates" }
                    }
                    "Widget" -> {
                        N2K02DashboardPanel {
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text("Appearance", style = MaterialTheme.typography.titleMedium)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    FilterChip(
                                        selected = theme == "dark", onClick = {
                                            theme = "dark"; ChargeWattSettings.setTheme(context, theme); onRefresh()
                                        }, label = { Text("Dark") }
                                    )
                                    FilterChip(
                                        selected = theme == "transparent", onClick = {
                                            theme = "transparent"; ChargeWattSettings.setTheme(context, theme); onRefresh()
                                        }, label = { Text("Transparent") }
                                    )
                                    FilterChip(
                                        selected = theme == "compact", onClick = {
                                            theme = "compact"; ChargeWattSettings.setTheme(context, theme); onRefresh()
                                        }, label = { Text("Compact") }
                                    )
                                }
                                ListItem(
                                    headlineContent = { Text("Widget border") },
                                    supportingContent = { Text(if (showBorder) "Outline visible" else "Outline hidden") },
                                    trailingContent = {
                                        Switch(checked = showBorder, onCheckedChange = { enabled ->
                                            showBorder = enabled
                                            ChargeWattSettings.setShowBorder(context, enabled)
                                            onRefresh()
                                        })
                                    }
                                )
                                HorizontalDivider()
                                Text("Primary speed unit", style = MaterialTheme.typography.titleMedium)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilterChip(selected = unit == "W", onClick = {
                                        unit = "W"; ChargeWattSettings.setUnit(context, unit); onRefresh()
                                    }, label = { Text("Watt (W)") })
                                    FilterChip(selected = unit == "mA", onClick = {
                                        unit = "mA"; ChargeWattSettings.setUnit(context, unit); onRefresh()
                                    }, label = { Text("Current (mA)") })
                                }
                                HorizontalDivider()
                                Text("Widget refresh · " + interval + " second" + if (interval == 1) "" else "s",
                                    style = MaterialTheme.typography.titleMedium)
                                Slider(
                                    value = interval.toFloat(),
                                    onValueChange = {
                                        interval = BatteryMath.refreshSeconds(it.roundToInt())
                                        ChargeWattSettings.setInterval(context, interval)
                                    },
                                    valueRange = 1f..10f, steps = 8
                                )
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("1 sec", style = MaterialTheme.typography.labelSmall)
                                    Text("10 sec", style = MaterialTheme.typography.labelSmall)
                                }
                                ListItem(
                                    headlineContent = { Text("Automatic refresh") },
                                    supportingContent = { Text("Slows down to save battery when readings are steady or battery saver is on") },
                                    trailingContent = {
                                        Switch(checked = automatic, onCheckedChange = { enabled ->
                                            automatic = enabled
                                            ChargeWattSettings.setAutomaticRefresh(context, enabled)
                                        })
                                    }
                                )
                                Text(
                                    "Updates pause while the screen is off and resume as soon as it turns on. Android can still delay an update to save power.",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    "Startup" -> {
                        N2K02DashboardPanel {
                            ListItem(
                                headlineContent = { Text("Start on boot") },
                                supportingContent = { Text("Resume widget updates after your phone restarts. Needs a chargeWatt widget on the Home screen.") },
                                leadingContent = { Icon(Icons.Default.BatteryChargingFull, contentDescription = null) },
                                trailingContent = { Switch(checked = startOnBoot, onCheckedChange = { startOnBoot = it; ChargeWattSettings.setStartOnBoot(context, it) }) },
                            )
                        }
                    }
                    "Details" -> {
                        BatteryDetailsDashboard(reading = reading, unit = unit)
                    }
                    "Updates" -> {
                        N2K02UpdateScreen(
                            controller = ChargeWattUpdater.controller,
                            installGuard = ChargeWattUpdater.installGuard,
                            experimentalEnabled = experimentalEnabled,
                            onExperimentalEnabledChange = ChargeWattUpdater::setExperimentalEnabled,
                        )
                    }
                }
            }
        }
}

@Composable
private fun SettingsMenuRow(
    title: String, subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    trailing: @Composable (() -> Unit)? = null,
    action: () -> Unit
) {
    Surface(shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        ListItem(
            headlineContent = { Text(title) },
            supportingContent = { Text(subtitle) },
            leadingContent = {
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                }
            },
            trailingContent = trailing,
            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = action)
        )
    }
}


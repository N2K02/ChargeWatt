package dev.n2k02.chargewatt

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

/** The background widget sampler is only needed on a visible screen outside the Activity. */
internal data class WidgetEligibility(val screenOn: Boolean, val activityResumed: Boolean) {
    val allowed: Boolean get() = screenOn && !activityResumed
}

/** Atomic state and event-driven suspension. No periodic timer while the dashboard owns sampling. */
internal class WidgetScreenGate(initiallyOn: Boolean = true) {
    private val state = MutableStateFlow(WidgetEligibility(initiallyOn, false))
    val changes: StateFlow<WidgetEligibility> = state.asStateFlow()
    val maySample: Boolean get() = state.value.allowed

    fun set(value: Boolean) { state.update { it.copy(screenOn = value) } }
    fun setActivityResumed(value: Boolean) { state.update { it.copy(activityResumed = value) } }

    /** True when either gate had to open: refresh once from a fresh snapshot on ownership transfer. */
    suspend fun awaitOn(onBlocked: (WidgetEligibility) -> Unit = {}): Boolean {
        val current = state.value
        if (current.allowed) return false
        onBlocked(current)
        state.first { it.allowed }
        return true
    }

    /** Wait only for a visible background interval, ending early on display/Activity change. */
    suspend fun sleep(ms: Long) {
        withTimeoutOrNull(ms) { state.first { !it.allowed } }
    }
}

/** All Activity and service lifecycle changes feed one source of truth. */
internal object WidgetPollingActivityState {
    val screenGate = WidgetScreenGate()
    var resumed: Boolean
        get() = screenGate.changes.value.activityResumed
        set(value) { screenGate.setActivityResumed(value) }
    @Volatile var serviceRunning: Boolean = false
}

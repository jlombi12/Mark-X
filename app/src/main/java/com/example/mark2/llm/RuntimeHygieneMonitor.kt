package com.example.mark2.llm

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.os.PowerManager
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure, immutable snapshot of Android 14/15 memory trim and thermal state
 * so all backoff decisions remain deterministic and JVM-testable.
 */
data class HygieneSnapshot(
    val trimLevel: Int = 0,
    val isLowMemory: Boolean = false,
    val availableRamMb: Long = Long.MAX_VALUE,
    val thermalStatus: Int = RuntimeHygieneMonitor.THERMAL_STATUS_NONE,
    val thermalHeadroom: Float = Float.NaN
)

enum class HygieneTier {
    NORMAL,
    UI_HIDDEN_TRIM,
    BACKGROUND_MEMORY_BACKOFF,
    THERMAL_MODERATE_BACKOFF,
    THERMAL_SEVERE_DEFER
}

data class HygienePolicy(
    val tier: HygieneTier = HygieneTier.NORMAL,
    val clearDisposableCaches: Boolean = false,
    val pauseBackgroundJobs: Boolean = false,
    val unloadIdleSecondaryModels: Boolean = false,
    val preferFastLane: Boolean = false,
    val deferNonInteractiveInference: Boolean = false,
    val statusPill: String? = null
)

/**
 * API 34/35 Memory & Thermal Hygiene Monitor.
 *
 * Uses only active Android 14/15 `ComponentCallbacks2` trim levels
 * (`TRIM_MEMORY_UI_HIDDEN` and `TRIM_MEMORY_BACKGROUND`) alongside
 * `PowerManager.addThermalStatusListener` + `PowerManager.getThermalHeadroom(10)`.
 * Deliberately ignores deprecated `TRIM_MEMORY_RUNNING_*` levels and `onLowMemory()`.
 */
object RuntimeHygieneMonitor {
    private const val TAG = "RuntimeHygieneMonitor"

    // Exact Android SDK constant values mirrored for pure JVM testability
    const val TRIM_UI_HIDDEN = ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN // 20
    const val TRIM_BACKGROUND = ComponentCallbacks2.TRIM_MEMORY_BACKGROUND // 40
    const val THERMAL_STATUS_NONE = PowerManager.THERMAL_STATUS_NONE // 0
    const val THERMAL_STATUS_MODERATE = PowerManager.THERMAL_STATUS_MODERATE // 2
    const val THERMAL_STATUS_SEVERE = PowerManager.THERMAL_STATUS_SEVERE // 3

    const val MODERATE_HEADROOM_THRESHOLD = 0.85f
    const val SEVERE_HEADROOM_THRESHOLD = 0.95f
    const val DEFAULT_LOW_RAM_THRESHOLD_MB = 1024L

    private val registered = AtomicBoolean(false)
    private var componentCallbacks: ComponentCallbacks2? = null
    private var thermalListener: PowerManager.OnThermalStatusChangedListener? = null

    private val _snapshot = MutableStateFlow(HygieneSnapshot())
    val snapshot: StateFlow<HygieneSnapshot> = _snapshot.asStateFlow()

    private val _policy = MutableStateFlow(HygienePolicy())
    val policy: StateFlow<HygienePolicy> = _policy.asStateFlow()

    fun shouldPauseBackgroundJobs(): Boolean = _policy.value.pauseBackgroundJobs
    fun shouldPreferFastLane(): Boolean = _policy.value.preferFastLane
    fun shouldDeferNonInteractive(): Boolean = _policy.value.deferNonInteractiveInference

    /**
     * Pure policy evaluation function (zero Android framework dependency at call time).
     * Handles `NaN` thermal headroom gracefully when unsupported by the SoC/HAL.
     */
    fun evaluatePolicy(
        snapshot: HygieneSnapshot,
        lowRamThresholdMb: Long = DEFAULT_LOW_RAM_THRESHOLD_MB
    ): HygienePolicy {
        val validHeadroom = !snapshot.thermalHeadroom.isNaN() && snapshot.thermalHeadroom >= 0f
        val isThermalSevere = snapshot.thermalStatus >= THERMAL_STATUS_SEVERE ||
            (validHeadroom && snapshot.thermalHeadroom >= SEVERE_HEADROOM_THRESHOLD)
        val isThermalModerate = !isThermalSevere && (
            snapshot.thermalStatus >= THERMAL_STATUS_MODERATE ||
                (validHeadroom && snapshot.thermalHeadroom >= MODERATE_HEADROOM_THRESHOLD)
            )

        // Only react to active Android 14/15 trim levels (ignore deprecated TRIM_MEMORY_RUNNING_* < 20)
        val isBackgroundTrim = snapshot.trimLevel >= TRIM_BACKGROUND
        val isUiHiddenTrim = !isBackgroundTrim && snapshot.trimLevel == TRIM_UI_HIDDEN
        val lowRamPressure = snapshot.isLowMemory || snapshot.availableRamMb < lowRamThresholdMb

        val clearCaches = isThermalSevere || isBackgroundTrim || isUiHiddenTrim
        val pauseBackground = isThermalSevere || isThermalModerate || isBackgroundTrim
        val unloadSecondary = isBackgroundTrim && lowRamPressure
        val preferFast = isThermalSevere || isThermalModerate
        val deferNonInteractive = isThermalSevere

        val tier = when {
            isThermalSevere -> HygieneTier.THERMAL_SEVERE_DEFER
            isThermalModerate -> HygieneTier.THERMAL_MODERATE_BACKOFF
            isBackgroundTrim -> HygieneTier.BACKGROUND_MEMORY_BACKOFF
            isUiHiddenTrim -> HygieneTier.UI_HIDDEN_TRIM
            else -> HygieneTier.NORMAL
        }

        val pill = when {
            isThermalSevere -> "Thermal Severe • Non-interactive deferred"
            isThermalModerate -> "Thermal Moderate • Preferring Fast Lane"
            unloadSecondary -> "Memory Backoff • Idle models unloaded"
            else -> null
        }

        return HygienePolicy(
            tier = tier,
            clearDisposableCaches = clearCaches,
            pauseBackgroundJobs = pauseBackground,
            unloadIdleSecondaryModels = unloadSecondary,
            preferFastLane = preferFast,
            deferNonInteractiveInference = deferNonInteractive,
            statusPill = pill
        )
    }

    fun register(context: Context) {
        if (!registered.compareAndSet(false, true)) return
        val appContext = context.applicationContext

        val callbacks = object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                onTrimMemoryLevel(appContext, level)
            }

            override fun onConfigurationChanged(newConfig: Configuration) = Unit

            @Deprecated("Deprecated in API 34; deliberately ignored in favor of onTrimMemory")
            override fun onLowMemory() = Unit
        }
        componentCallbacks = callbacks
        runCatching { appContext.registerComponentCallbacks(callbacks) }
            .onFailure { Log.w(TAG, "Failed to register ComponentCallbacks2: ${it.message}") }

        val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (pm != null) {
            val listener = PowerManager.OnThermalStatusChangedListener { status ->
                val headroom = readThermalHeadroomSafe(pm)
                updateSnapshot { current ->
                    current.copy(thermalStatus = status, thermalHeadroom = headroom)
                }
            }
            thermalListener = listener
            runCatching { pm.addThermalStatusListener(listener) }
                .onFailure { Log.w(TAG, "Failed to register thermal listener: ${it.message}") }

            val initialStatus = runCatching { pm.currentThermalStatus }.getOrDefault(THERMAL_STATUS_NONE)
            val initialHeadroom = readThermalHeadroomSafe(pm)
            updateSnapshot { current ->
                current.copy(thermalStatus = initialStatus, thermalHeadroom = initialHeadroom)
            }
        }
    }

    fun unregister(context: Context) {
        if (!registered.compareAndSet(true, false)) return
        val appContext = context.applicationContext
        componentCallbacks?.let { cb ->
            runCatching { appContext.unregisterComponentCallbacks(cb) }
        }
        componentCallbacks = null

        val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        thermalListener?.let { listener ->
            runCatching { pm?.removeThermalStatusListener(listener) }
        }
        thermalListener = null
    }

    /**
     * Resets background/UI-hidden trim level when the user brings the app back to the foreground,
     * while refreshing live thermal status and headroom.
     */
    fun onForegroundResumed(context: Context) {
        val pm = context.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val status = runCatching { pm?.currentThermalStatus ?: THERMAL_STATUS_NONE }
            .getOrDefault(THERMAL_STATUS_NONE)
        val headroom = if (pm != null) readThermalHeadroomSafe(pm) else Float.NaN
        updateSnapshot { current ->
            current.copy(
                trimLevel = 0,
                thermalStatus = status,
                thermalHeadroom = headroom
            )
        }
    }

    fun onTrimMemoryLevel(context: Context, level: Int) {
        // Ignore deprecated TRIM_MEMORY_RUNNING_* levels (< TRIM_UI_HIDDEN)
        if (level < TRIM_UI_HIDDEN) return
        val memInfo = readMemoryInfoSafe(context)
        val pm = context.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val headroom = if (pm != null) readThermalHeadroomSafe(pm) else _snapshot.value.thermalHeadroom
        updateSnapshot { current ->
            current.copy(
                trimLevel = level,
                isLowMemory = memInfo.first,
                availableRamMb = memInfo.second,
                thermalHeadroom = headroom
            )
        }
    }

    fun refreshThermalState(context: Context) {
        val pm = context.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        val status = runCatching { pm.currentThermalStatus }.getOrDefault(THERMAL_STATUS_NONE)
        val headroom = readThermalHeadroomSafe(pm)
        updateSnapshot { current ->
            current.copy(thermalStatus = status, thermalHeadroom = headroom)
        }
    }

    /**
     * Test/runtime helper to update state and dispatch resulting policy transitions.
     */
    internal fun applySnapshotForTesting(snapshot: HygieneSnapshot): HygienePolicy {
        _snapshot.value = snapshot
        val evaluated = evaluatePolicy(snapshot)
        _policy.value = evaluated
        return evaluated
    }

    internal fun resetForTesting() {
        _snapshot.value = HygieneSnapshot()
        _policy.value = HygienePolicy()
    }

    private fun updateSnapshot(transform: (HygieneSnapshot) -> HygieneSnapshot) {
        val next = transform(_snapshot.value)
        _snapshot.value = next
        val nextPolicy = evaluatePolicy(next)
        _policy.value = nextPolicy
        dispatchPolicyToEngine(nextPolicy)
    }

    private fun dispatchPolicyToEngine(policy: HygienePolicy) {
        if (policy.unloadIdleSecondaryModels) {
            LlmEngine.unloadIdleSecondaryModels()
        } else if (policy.clearDisposableCaches) {
            LlmEngine.trimDisposableCaches()
        }
        LlmEngine.updateThermalStatusPill(policy.statusPill)
    }

    private fun readThermalHeadroomSafe(pm: PowerManager): Float =
        runCatching { pm.getThermalHeadroom(10) }.getOrDefault(Float.NaN)

    private fun readMemoryInfoSafe(context: Context): Pair<Boolean, Long> {
        val am = context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return false to Long.MAX_VALUE
        val info = ActivityManager.MemoryInfo()
        return runCatching {
            am.getMemoryInfo(info)
            val availMb = info.availMem / (1024L * 1024L)
            info.lowMemory to availMb
        }.getOrDefault(false to Long.MAX_VALUE)
    }
}

package com.wujingfeng.carstandby

import android.animation.ValueAnimator
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.view.Window
import java.util.Calendar
import kotlin.math.abs

/**
 * 车载日夜自动调光与夜间暗红光控制器：
 * 同时支持 Activity Window 调光以及后台全屏 WindowManager 悬浮窗（TYPE_APPLICATION_OVERLAY）调光。
 */
class AmbientLightController(
    private val context: Context,
    private val brightnessGetter: () -> Float,
    private val brightnessApplier: (Float) -> Unit,
    private val onNightRedStateChanged: (isNightRed: Boolean, currentLux: Float) -> Unit
) : SensorEventListener {

    constructor(
        context: Context,
        window: Window,
        onNightRedStateChanged: (isNightRed: Boolean, currentLux: Float) -> Unit
    ) : this(
        context = context,
        brightnessGetter = { window.attributes.screenBrightness },
        brightnessApplier = { value ->
            val lp = window.attributes
            lp.screenBrightness = value.coerceIn(0.04f, 1.0f)
            window.attributes = lp
        },
        onNightRedStateChanged = onNightRedStateChanged
    )

    private val sensorManager =
        context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val lightSensor: Sensor? =
        sensorManager?.getDefaultSensor(Sensor.TYPE_LIGHT)
    private val handler = Handler(Looper.getMainLooper())

    private var isStarted = false
    private var hasInitialSample = false
    private var smoothedLux = 80f
    private var appliedBrightness = -1f
    private var brightnessAnimator: ValueAnimator? = null

    private var currentNightRed = false
    private var pendingNightRedTarget: Boolean? = null
    private var manualRedOverride: Boolean? = null

    private val nightRedDebounceRunnable = Runnable {
        val target = pendingNightRedTarget ?: return@Runnable
        pendingNightRedTarget = null
        if (manualRedOverride == null && currentNightRed != target) {
            currentNightRed = target
            onNightRedStateChanged(currentNightRed, smoothedLux)
        }
    }

    fun start() {
        if (isStarted) return
        isStarted = true
        hasInitialSample = false
        manualRedOverride = null

        val sm = sensorManager
        val sensor = lightSensor
        var registered = false
        if (sm != null && sensor != null) {
            try {
                registered = sm.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL)
            } catch (_: Throwable) {
                registered = false
            }
        }

        if (!registered) {
            val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            val isNightByClock = (hour >= 19 || hour < 7)
            smoothedLux = if (isNightByClock) 5f else 350f
            applyBrightnessSmoothly(if (isNightByClock) 0.12f else 0.82f)
            val wantRed = isNightByClock && AppPrefs.isNightRedEnabled(context)
            currentNightRed = manualRedOverride ?: wantRed
            onNightRedStateChanged(currentNightRed, smoothedLux)
        }
    }

    fun stop() {
        if (!isStarted) return
        isStarted = false
        handler.removeCallbacks(nightRedDebounceRunnable)
        brightnessAnimator?.cancel()
        try {
            if (lightSensor != null) {
                sensorManager?.unregisterListener(this)
            }
        } catch (_: Throwable) {
        }
    }

    fun toggleManualRedPreview(): Boolean {
        val next = !(manualRedOverride ?: currentNightRed)
        manualRedOverride = next
        currentNightRed = next
        if (next) {
            applyBrightnessSmoothly(0.16f)
        } else {
            applyBrightnessSmoothly(mapLuxToBrightness(smoothedLux.coerceAtLeast(180f)))
        }
        onNightRedStateChanged(currentNightRed, smoothedLux)
        return currentNightRed
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null || event.sensor?.type != Sensor.TYPE_LIGHT) return
        val rawLux = event.values?.firstOrNull()?.coerceAtLeast(0f) ?: return

        smoothedLux = if (!hasInitialSample) {
            hasInitialSample = true
            rawLux
        } else {
            smoothedLux * 0.72f + rawLux * 0.28f
        }

        if (manualRedOverride == null) {
            val targetBrightness = mapLuxToBrightness(smoothedLux)
            applyBrightnessSmoothly(targetBrightness)
            evaluateNightRedTransition(smoothedLux)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun evaluateNightRedTransition(lux: Float) {
        if (!AppPrefs.isNightRedEnabled(context)) {
            handler.removeCallbacks(nightRedDebounceRunnable)
            pendingNightRedTarget = null
            if (currentNightRed) {
                currentNightRed = false
                onNightRedStateChanged(false, lux)
            }
            return
        }

        val desired: Boolean = when {
            !currentNightRed && lux < 14f -> true
            currentNightRed && lux > 28f -> false
            else -> currentNightRed
        }

        if (desired != currentNightRed) {
            if (pendingNightRedTarget != desired) {
                pendingNightRedTarget = desired
                handler.removeCallbacks(nightRedDebounceRunnable)
                val delay = if (appliedBrightness < 0f && lux < 6f) 800L else 1500L
                handler.postDelayed(nightRedDebounceRunnable, delay)
            }
        } else {
            pendingNightRedTarget = null
            handler.removeCallbacks(nightRedDebounceRunnable)
        }
    }

    private fun mapLuxToBrightness(lux: Float): Float {
        return when {
            lux <= 2f -> 0.06f
            lux <= 15f -> lerp(0.06f, 0.16f, (lux - 2f) / 13f)
            lux <= 120f -> lerp(0.16f, 0.46f, (lux - 15f) / 105f)
            lux <= 900f -> lerp(0.46f, 0.86f, (lux - 120f) / 780f)
            lux <= 2500f -> lerp(0.86f, 1.00f, (lux - 900f) / 1600f)
            else -> 1.00f
        }.coerceIn(0.05f, 1.0f)
    }

    private fun applyBrightnessSmoothly(target: Float) {
        if (appliedBrightness >= 0f && abs(target - appliedBrightness) < 0.03f) {
            return
        }
        val currentWinVal = try {
            brightnessGetter()
        } catch (_: Throwable) {
            -1f
        }
        val start = if (appliedBrightness < 0f) {
            target
        } else {
            currentWinVal.takeIf { it > 0f } ?: appliedBrightness
        }
        appliedBrightness = target

        brightnessAnimator?.cancel()
        if (abs(target - start) < 0.01f) {
            safeApplyBrightness(target)
            return
        }

        brightnessAnimator = ValueAnimator.ofFloat(start, target).apply {
            duration = 700L
            addUpdateListener { anim ->
                safeApplyBrightness(anim.animatedValue as Float)
            }
            start()
        }
    }

    private fun safeApplyBrightness(value: Float) {
        try {
            brightnessApplier(value.coerceIn(0.04f, 1.0f))
        } catch (_: Throwable) {
        }
    }

    private fun lerp(a: Float, b: Float, t: Float): Float =
        a + (b - a) * t.coerceIn(0f, 1f)
}

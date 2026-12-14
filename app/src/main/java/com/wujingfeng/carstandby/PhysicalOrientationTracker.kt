package com.wujingfeng.carstandby

import android.content.Context
import android.content.res.Configuration
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import kotlin.math.abs
import kotlin.math.hypot

/**
 * 通用高精度三维重力横竖屏姿态检测器：
 * 1. 采用真实毫秒时间确认（持续稳定 >= 420ms 才触发切换），彻底解决旗舰机高频加速度传感器（100~250Hz）
 *    按采样次数计数导致 20ms 瞬时抖动误判退出的问题。
 * 2. 引入宽角度迟滞死区（约 36°~54° 缓冲带），放置手机或行车震动时画面稳如磐石，
 *    真正横置时顺滑进入，真正竖起时干净退出。
 */
class PhysicalOrientationTracker(
    private val context: Context,
    private val confirmDurationMs: Long = 420L,
    private val onPoseChanged: (Pose) -> Unit
) : SensorEventListener {

    enum class Pose {
        UNKNOWN,
        LANDSCAPE,
        PORTRAIT,
        FLAT
    }

    private val sensorManager =
        context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val accelerometer: Sensor? =
        sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    var currentPose: Pose = Pose.UNKNOWN
        private set

    private var registered = false
    private var filterInitialized = false
    private var gx = 0f
    private var gy = 0f
    private var gz = 0f

    private var candidatePose: Pose = Pose.UNKNOWN
    private var candidateStartElapsedMs: Long = 0L

    fun start() {
        if (registered) return
        filterInitialized = false
        candidatePose = Pose.UNKNOWN
        candidateStartElapsedMs = 0L
        currentPose = Pose.UNKNOWN

        val sm = sensorManager
        val sensor = accelerometer
        if (sm != null && sensor != null) {
            try {
                registered = sm.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
            } catch (_: Throwable) {
                registered = false
            }
        }

        if (!registered) {
            val isSysLand =
                context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            val fallback = if (isSysLand) Pose.LANDSCAPE else Pose.PORTRAIT
            currentPose = fallback
            onPoseChanged(fallback)
        }
    }

    fun stop() {
        if (!registered) return
        try {
            sensorManager?.unregisterListener(this)
        } catch (_: Throwable) {
        }
        registered = false
        filterInitialized = false
        candidatePose = Pose.UNKNOWN
        candidateStartElapsedMs = 0L
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null || event.sensor?.type != Sensor.TYPE_ACCELEROMETER) return
        val values = event.values
        if (values == null || values.size < 3) return

        val rx = values[0]
        val ry = values[1]
        val rz = values[2]

        if (!filterInitialized) {
            gx = rx
            gy = ry
            gz = rz
            filterInitialized = true
        } else {
            gx = gx * 0.70f + rx * 0.30f
            gy = gy * 0.70f + ry * 0.30f
            gz = gz * 0.70f + rz * 0.30f
        }

        val ax = abs(gx)
        val ay = abs(gy)
        val az = abs(gz)
        val inPlane = hypot(ax, ay)

        val detected: Pose = when {
            // 明确横屏姿态（距水平横置约 <= 36°，且具备足够立起倾角）
            inPlane >= 3.8f && ax >= 4.6f && ax >= ay * 1.38f -> Pose.LANDSCAPE
            // 明确竖屏姿态（距垂直竖置约 <= 36°，且具备足够立起倾角）
            inPlane >= 3.8f && ay >= 4.6f && ay >= ax * 1.38f -> Pose.PORTRAIT
            // 完全水平平放在桌面上
            az >= 8.9f && inPlane < 2.4f -> Pose.FLAT
            // 处于 36°~54° 旋转过渡缓冲带：保持当前状态，杜绝临界角度闪烁抖动
            else -> currentPose
        }

        val nowMs = SystemClock.elapsedRealtime()

        if (detected == Pose.UNKNOWN || detected == currentPose) {
            candidatePose = detected
            candidateStartElapsedMs = 0L
            return
        }

        if (detected != candidatePose) {
            candidatePose = detected
            candidateStartElapsedMs = nowMs
            return
        }

        if (candidateStartElapsedMs > 0L && (nowMs - candidateStartElapsedMs) >= confirmDurationMs) {
            currentPose = detected
            candidateStartElapsedMs = 0L
            try {
                onPoseChanged(currentPose)
            } catch (_: Throwable) {
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}

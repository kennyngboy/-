package com.wujingfeng.carstandby

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArraySet

/**
 * 进程内轻量事件总线：
 * 替代自定义跨组件 BroadcastReceiver，彻底规避 Android 14/15/16 动态广播导出标志兼容问题，0 延迟、绝不崩溃。
 */
object AppStateBus {
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    var isServiceRunning: Boolean = false

    @Volatile
    var isChargingMatched: Boolean = false

    @Volatile
    var currentPose: PhysicalOrientationTracker.Pose = PhysicalOrientationTracker.Pose.UNKNOWN

    @Volatile
    var isStandbyShowing: Boolean = false

    private val statusListeners = CopyOnWriteArraySet<() -> Unit>()
    private val standbyDismissListeners = CopyOnWriteArraySet<() -> Unit>()

    fun addStatusListener(listener: () -> Unit) {
        statusListeners.add(listener)
    }

    fun removeStatusListener(listener: () -> Unit) {
        statusListeners.remove(listener)
    }

    fun notifyStatusChanged() {
        mainHandler.post {
            for (l in statusListeners) {
                try {
                    l.invoke()
                } catch (_: Throwable) {
                }
            }
        }
    }

    fun addStandbyDismissListener(listener: () -> Unit) {
        standbyDismissListeners.add(listener)
    }

    fun removeStandbyDismissListener(listener: () -> Unit) {
        standbyDismissListeners.remove(listener)
    }

    fun requestDismissStandby() {
        mainHandler.post {
            for (l in standbyDismissListeners) {
                try {
                    l.invoke()
                } catch (_: Throwable) {
                }
            }
        }
    }
}

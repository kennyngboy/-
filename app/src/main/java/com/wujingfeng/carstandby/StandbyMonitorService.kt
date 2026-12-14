package com.wujingfeng.carstandby

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.core.app.NotificationCompat

/**
 * 全品牌通用后台无线充电 + 横竖屏监听与悬浮待机直出服务（v2.1.0）：
 * 1. 采用 WindowManager (TYPE_APPLICATION_OVERLAY) 直接在后台弹出全屏待机画面，
 *    彻底绕过 Android 14~16 与国产系统对后台 Service.startActivity() 的拦截！
 * 2. 结合广播 + 亮屏期 2 秒轻量电池快照巡检，兼容无线充电器 Qi 握手延迟与后台广播节流。
 * 3. 充电期间挂载 1x1 全透明无触控保活锚点与局部唤醒锁，防止定制系统冻结后台重力传感器；平时不充电 0 开销。
 */
class StandbyMonitorService : Service() {

    companion object {
        private const val CHANNEL_MONITOR_ID = "standby_universal_monitor"
        private const val NOTIFY_ID_FOREGROUND = 1001

        @Volatile
        private var manualDismissedInCurrentLandscape: Boolean = false

        fun markManualDismissInCurrentLandscape() {
            manualDismissedInCurrentLandscape = true
        }

        fun startOrRefresh(context: Context) {
            if (!AppPrefs.isServiceEnabled(context)) return
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, StandbyMonitorService::class.java)
            try {
                appCtx.startService(intent)
            } catch (_: Throwable) {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        appCtx.startForegroundService(intent)
                    }
                } catch (_: Throwable) {
                }
            }
        }

        fun stopService(context: Context) {
            try {
                context.applicationContext.stopService(
                    Intent(context.applicationContext, StandbyMonitorService::class.java)
                )
            } catch (_: Throwable) {
            }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var notificationManager: NotificationManager? = null
    private var windowManager: WindowManager? = null
    private lateinit var orientationTracker: PhysicalOrientationTracker
    private lateinit var overlayController: StandbyOverlayController

    private var chargingCpuWakeLock: PowerManager.WakeLock? = null
    private var chargingSensorAnchorView: View? = null

    private var isForegroundPromoted = false
    private var hasMicTypePromoted = false
    private var isTargetCharging = false
    private var isPhysicalLandscape = false
    private var lastLaunchElapsedMs = 0L
    private var receiversRegistered = false

    private val unplugConfirmRunnable = Runnable {
        val snapshot = readStickyBatteryIntent()
        if (!AppPrefs.isTargetCharging(this, snapshot)) {
            onChargingStoppedConfirmed()
        }
    }

    // 亮屏非锁屏状态下的 2 秒轻量充电状态巡检：防止部分系统延迟分发后台 ACTION_BATTERY_CHANGED 或无线充 Qi 握手延迟
    private val batteryPollWatchdog = object : Runnable {
        override fun run() {
            if (AppPrefs.isServiceEnabled(this@StandbyMonitorService) && isUnlockedAndInteractive()) {
                val snapshot = readStickyBatteryIntent()
                handleBatterySnapshot(snapshot)
            }
            if (isScreenInteractive()) {
                handler.postDelayed(this, 2000L)
            }
        }
    }

    private val systemEventReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            try {
                when (action) {
                    Intent.ACTION_BATTERY_CHANGED -> {
                        handleBatterySnapshot(intent)
                    }

                    Intent.ACTION_POWER_CONNECTED -> {
                        handleBatterySnapshot(readStickyBatteryIntent())
                        // 无线充刚放上去 300ms~1000ms 内完成无线协议握手后再复核两次
                        handler.postDelayed({
                            handleBatterySnapshot(readStickyBatteryIntent())
                        }, 350L)
                        handler.postDelayed({
                            handleBatterySnapshot(readStickyBatteryIntent())
                        }, 1000L)
                    }

                    Intent.ACTION_POWER_DISCONNECTED -> {
                        handler.removeCallbacks(unplugConfirmRunnable)
                        handler.postDelayed(unplugConfirmRunnable, 650L)
                    }

                    Intent.ACTION_SCREEN_ON,
                    Intent.ACTION_USER_PRESENT -> {
                        handler.removeCallbacks(batteryPollWatchdog)
                        handler.post(batteryPollWatchdog)
                        evaluateAndShowIfEligible()
                    }

                    Intent.ACTION_SCREEN_OFF -> {
                        handler.removeCallbacks(batteryPollWatchdog)
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        notificationManager =
            getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        windowManager =
            getSystemService(Context.WINDOW_SERVICE) as? WindowManager

        overlayController = StandbyOverlayController(this)

        orientationTracker = PhysicalOrientationTracker(
            context = this,
            confirmDurationMs = 420L
        ) { pose ->
            handlePoseChanged(pose)
        }

        createMonitorNotificationChannel()
        ensurePromotedToForeground()

        AppStateBus.isServiceRunning = true
        registerSystemBroadcasts()

        handleBatterySnapshot(readStickyBatteryIntent())
        handler.post(batteryPollWatchdog)
        AppStateBus.notifyStatusChanged()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!isForegroundPromoted || (!hasMicTypePromoted && UniversalPermissionHelper.isMicPermissionGranted(this))) {
            ensurePromotedToForeground()
        }
        handleBatterySnapshot(readStickyBatteryIntent())
        handler.removeCallbacks(batteryPollWatchdog)
        handler.post(batteryPollWatchdog)
        return START_STICKY
    }

    override fun onDestroy() {
        AppStateBus.isServiceRunning = false
        AppStateBus.isChargingMatched = false
        AppStateBus.currentPose = PhysicalOrientationTracker.Pose.UNKNOWN
        isForegroundPromoted = false
        handler.removeCallbacksAndMessages(null)
        orientationTracker.stop()
        overlayController.destroyImmediate()
        detachChargingSensorAnchor()
        releaseChargingWakeLock()
        unregisterSystemBroadcasts()
        AppStateBus.notifyStatusChanged()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun handlePoseChanged(pose: PhysicalOrientationTracker.Pose) {
        AppStateBus.currentPose = pose
        when (pose) {
            PhysicalOrientationTracker.Pose.LANDSCAPE -> {
                isPhysicalLandscape = true
                AppStateBus.notifyStatusChanged()
                evaluateAndShowIfEligible()
            }

            PhysicalOrientationTracker.Pose.PORTRAIT -> {
                isPhysicalLandscape = false
                manualDismissedInCurrentLandscape = false
                lastLaunchElapsedMs = 0L
                AppStateBus.notifyStatusChanged()

                // 手机转回竖屏：若后台全屏悬浮待机已展示且已度过 800ms 放置缓冲期，立即平滑退出退回桌面
                if (overlayController.isShowing && overlayController.shownDurationMs >= 800L) {
                    overlayController.dismiss(isManualUserTap = false)
                } else if (overlayController.isShowing) {
                    handler.postDelayed({
                        if (!isPhysicalLandscape && overlayController.isShowing) {
                            overlayController.dismiss(isManualUserTap = false)
                        }
                    }, 820L - overlayController.shownDurationMs)
                }
                handler.postDelayed({
                    if (isTargetCharging && !overlayController.isShowing) {
                        attachChargingSensorAnchorIfAllowed()
                    }
                }, 260L)
                AppStateBus.requestDismissStandby()
            }

            PhysicalOrientationTracker.Pose.FLAT,
            PhysicalOrientationTracker.Pose.UNKNOWN -> {
                AppStateBus.notifyStatusChanged()
            }
        }
    }

    private fun handleBatterySnapshot(batteryIntent: Intent?) {
        overlayController.onBatteryUpdated(batteryIntent)

        val nowCharging = AppPrefs.isTargetCharging(this, batteryIntent)
        if (nowCharging) {
            handler.removeCallbacks(unplugConfirmRunnable)
            val newlyStarted = !isTargetCharging
            isTargetCharging = true
            AppStateBus.isChargingMatched = true
            if (newlyStarted) {
                manualDismissedInCurrentLandscape = false
                updateNotificationSafely()
            }

            // 充电期间防冻结保活：确保手机在桌面后台时重力传感器依然 100% 实时响应横竖屏旋转
            acquireChargingWakeLock()
            if (!overlayController.isShowing) {
                attachChargingSensorAnchorIfAllowed()
            }
            orientationTracker.start()
            if (orientationTracker.currentPose == PhysicalOrientationTracker.Pose.LANDSCAPE) {
                isPhysicalLandscape = true
            }
            AppStateBus.notifyStatusChanged()
            evaluateAndShowIfEligible()
        } else {
            if (isTargetCharging) {
                handler.removeCallbacks(unplugConfirmRunnable)
                handler.postDelayed(unplugConfirmRunnable, 650L)
            } else {
                AppStateBus.isChargingMatched = false
                orientationTracker.stop()
                detachChargingSensorAnchor()
                releaseChargingWakeLock()
                AppStateBus.notifyStatusChanged()
            }
        }
    }

    private fun onChargingStoppedConfirmed() {
        isTargetCharging = false
        isPhysicalLandscape = false
        manualDismissedInCurrentLandscape = false
        lastLaunchElapsedMs = 0L
        AppStateBus.isChargingMatched = false
        AppStateBus.currentPose = PhysicalOrientationTracker.Pose.UNKNOWN
        orientationTracker.stop()
        detachChargingSensorAnchor()
        releaseChargingWakeLock()
        updateNotificationSafely()
        AppStateBus.notifyStatusChanged()

        // 停止无线充电时自动退出全屏悬浮待机与前台待机页
        if (overlayController.isShowing) {
            overlayController.dismiss(isManualUserTap = false)
        }
        AppStateBus.requestDismissStandby()
    }

    private fun evaluateAndShowIfEligible() {
        if (!AppPrefs.isServiceEnabled(this)) return
        if (!isTargetCharging || !isPhysicalLandscape) return
        if (manualDismissedInCurrentLandscape) return
        if (overlayController.isShowing || AppStateBus.isStandbyShowing) return
        if (!isUnlockedAndInteractive()) return

        val now = SystemClock.elapsedRealtime()
        if (now - lastLaunchElapsedMs < 900L) return
        lastLaunchElapsedMs = now

        val batterySnapshot = readStickyBatteryIntent()

        // 优先使用后台 WindowManager 全屏悬浮窗直出（100% 不受后台启动 Activity 拦截！）
        if (UniversalPermissionHelper.isOverlayGranted(this)) {
            overlayController.show(batterySnapshot)
            if (overlayController.isShowing) {
                detachChargingSensorAnchor()
                return
            }
        }

        // 未授予悬浮窗权限时的前台降级兜底
        val launchIntent = Intent(this, StandbyActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION
            )
            putExtra(StandbyActivity.EXTRA_IS_PREVIEW, false)
        }
        try {
            startActivity(launchIntent)
        } catch (_: Throwable) {
        }
    }

    /**
     * 仅在无线充电接入且尚未全屏显示时挂载 1x1 全透明无焦点锚点：
     * 让国产定制系统识别本服务在充电期间拥有活跃悬浮视图，从而在桌面后台不冻结加速度传感器事件。
     */
    private fun attachChargingSensorAnchorIfAllowed() {
        if (chargingSensorAnchorView != null) return
        if (!UniversalPermissionHelper.isOverlayGranted(this)) return
        val wm = windowManager ?: return
        try {
            val anchor = View(this).apply {
                alpha = 0f
            }
            val lp = WindowManager.LayoutParams(
                1,
                1,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSPARENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = 0
                y = 0
            }
            wm.addView(anchor, lp)
            chargingSensorAnchorView = anchor
        } catch (_: Throwable) {
            chargingSensorAnchorView = null
        }
    }

    private fun detachChargingSensorAnchor() {
        val anchor = chargingSensorAnchorView ?: return
        chargingSensorAnchorView = null
        try {
            windowManager?.removeViewImmediate(anchor)
        } catch (_: Throwable) {
            try {
                windowManager?.removeView(anchor)
            } catch (_: Throwable) {
            }
        }
    }

    private fun acquireChargingWakeLock() {
        if (chargingCpuWakeLock?.isHeld == true) return
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            val wl = pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "CarStandBy:ChargingSensorLock"
            ).apply {
                setReferenceCounted(false)
            }
            // 最长持锁 4 小时安全兜底，拔电立即释放
            wl.acquire(4 * 60 * 60 * 1000L)
            chargingCpuWakeLock = wl
        } catch (_: Throwable) {
        }
    }

    private fun releaseChargingWakeLock() {
        val wl = chargingCpuWakeLock ?: return
        chargingCpuWakeLock = null
        try {
            if (wl.isHeld) {
                wl.release()
            }
        } catch (_: Throwable) {
        }
    }

    private fun isScreenInteractive(): Boolean {
        return try {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isInteractive ?: true
        } catch (_: Throwable) {
            true
        }
    }

    private fun isUnlockedAndInteractive(): Boolean {
        return try {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            val screenOn = pm?.isInteractive ?: true
            val keyguardLocked = km?.isKeyguardLocked ?: false
            screenOn && !keyguardLocked
        } catch (_: Throwable) {
            true
        }
    }

    private fun readStickyBatteryIntent(): Intent? {
        return try {
            registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } catch (_: Throwable) {
            null
        }
    }

    private fun createMonitorNotificationChannel() {
        try {
            val nm = notificationManager ?: return
            val channel = NotificationChannel(
                CHANNEL_MONITOR_ID,
                "待机显示后台检测",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "用于在非锁屏无线充电横屏时自动显示时间日历"
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        } catch (_: Throwable) {
        }
    }

    private fun buildMonitorNotification(): Notification {
        val mainIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            1000,
            mainIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val text = if (isTargetCharging) {
            "充电已连接 · 横屏自动弹出待机，转竖屏自动退出"
        } else {
            "等待无线充电 · 退回桌面后横屏充电即自动显示"
        }

        return NotificationCompat.Builder(this, CHANNEL_MONITOR_ID)
            .setSmallIcon(R.drawable.ic_standby_notify)
            .setContentTitle("无线充电时钟效果正在后台运行")
            .setContentText(text)
            .setContentIntent(pi)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun ensurePromotedToForeground(): Boolean {
        val notification = buildMonitorNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val micGranted = UniversalPermissionHelper.isMicPermissionGranted(this)
            if (micGranted) {
                try {
                    startForeground(
                        NOTIFY_ID_FOREGROUND,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                    )
                    isForegroundPromoted = true
                    hasMicTypePromoted = true
                    return true
                } catch (_: Throwable) {
                    // 若后台态暂不允许升级为 MICROPHONE 类型，平滑降级为 SPECIAL_USE 绝不崩溃
                }
            }
            return try {
                startForeground(
                    NOTIFY_ID_FOREGROUND,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
                isForegroundPromoted = true
                false.also { hasMicTypePromoted = false }.let { true }
            } catch (_: Throwable) {
                isForegroundPromoted = false
                false
            }
        } else {
            return try {
                startForeground(NOTIFY_ID_FOREGROUND, notification)
                isForegroundPromoted = true
                true
            } catch (_: Throwable) {
                isForegroundPromoted = false
                false
            }
        }
    }

    private fun updateNotificationSafely() {
        if (!isForegroundPromoted) return
        try {
            notificationManager?.notify(NOTIFY_ID_FOREGROUND, buildMonitorNotification())
        } catch (_: Throwable) {
        }
    }

    private fun registerSystemBroadcasts() {
        if (receiversRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(systemEventReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                registerReceiver(systemEventReceiver, filter)
            }
            receiversRegistered = true
        } catch (_: Throwable) {
        }
    }

    private fun unregisterSystemBroadcasts() {
        if (!receiversRegistered) return
        try {
            unregisterReceiver(systemEventReceiver)
        } catch (_: Throwable) {
        }
        receiversRegistered = false
    }
}

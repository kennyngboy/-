package com.wujingfeng.carstandby

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.viewpager2.widget.ViewPager2
import java.util.Calendar
import java.util.Date
import kotlin.math.abs

/**
 * 全屏待机预览/前台展示界面（支持三页左右滑动与第 3 页实时 MIC 拾音跳动波柱）：
 * - 在第 3 页点击授权提示可直接弹出系统麦克风授权弹窗，同意后当场激活声波柱跳动，并同步升级后台服务麦克风类型。
 */
class StandbyActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_IS_PREVIEW = "extra_is_preview"
    }

    private var isPreviewMode: Boolean = false
    private var hasVisitedLandscapeInPreview: Boolean = false
    private var openedAtElapsedMs: Long = 0L
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var shiftContainer: FrameLayout
    private lateinit var viewPager: ViewPager2
    private lateinit var pagerAdapter: StandbyPagerAdapter
    private lateinit var hudOverlayBar: LinearLayout
    private lateinit var dot0: View
    private lateinit var dot1: View
    private lateinit var btnCycleWaveColor: TextView
    private lateinit var btnToggleRedPreview: TextView
    private lateinit var ambientController: AmbientLightController
    private lateinit var orientationTracker: PhysicalOrientationTracker
    private lateinit var micAnalyzer: MicAudioAnalyzer

    private var batteryPct: Int = 85
    private var isWirelessCharging: Boolean = false
    private var isAnyCharging: Boolean = false
    private var isNightRedMode: Boolean = false
    private var lastMinuteOfYear: Int = -1
    private var lastDayOfYear: Int = -1
    private var burnInStepIndex: Int = 0
    private var batteryReceiverRegistered: Boolean = false
    private var isExiting: Boolean = false

    private val requestMicPermLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                StandbyMonitorService.startOrRefresh(this)
                syncMicStateForCurrentPage()
            } else {
                Toast.makeText(
                    this,
                    "需要授予麦克风权限才能通过 MIC 拾音显示跳动波柱",
                    Toast.LENGTH_LONG
                ).show()
                pushDisplayState(refreshCalendar = false)
            }
        }

    private val burnInOrbitDp = arrayOf(
        0f to 0f,
        4f to -2.5f,
        6.5f to 0f,
        4f to 2.5f,
        0f to 4f,
        -4f to 2.5f,
        -6.5f to 0f,
        -4f to -2.5f
    )

    private val dismissListener: () -> Unit = {
        if (!isPreviewMode && SystemClock.elapsedRealtime() - openedAtElapsedMs >= 800L) {
            exitStandbyCleanly(isManualUserTap = false)
        }
    }

    private val clockTickRunnable = object : Runnable {
        override fun run() {
            refreshClockAndBurnIn()
            val delay = 1000L - (System.currentTimeMillis() % 1000L)
            mainHandler.postDelayed(this, delay.coerceIn(200L, 1050L))
        }
    }

    private val hideHudRunnable = Runnable {
        hudOverlayBar.animate()
            .alpha(0f)
            .setDuration(320L)
            .withEndAction { hudOverlayBar.visibility = View.GONE }
            .start()
    }

    private val unplugExitDebounceRunnable = Runnable {
        if (!isPreviewMode && !isCurrentlyTargetCharging()) {
            exitStandbyCleanly(isManualUserTap = false)
        }
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val act = intent?.action ?: return
            try {
                when (act) {
                    Intent.ACTION_POWER_DISCONNECTED -> {
                        if (!isPreviewMode) {
                            mainHandler.removeCallbacks(unplugExitDebounceRunnable)
                            mainHandler.postDelayed(unplugExitDebounceRunnable, 650L)
                        }
                    }
                    Intent.ACTION_BATTERY_CHANGED -> {
                        parseBatterySnapshot(intent)
                        pushDisplayState(refreshCalendar = false)

                        if (!isPreviewMode && context != null) {
                            if (AppPrefs.isTargetCharging(context, intent)) {
                                mainHandler.removeCallbacks(unplugExitDebounceRunnable)
                            } else {
                                mainHandler.removeCallbacks(unplugExitDebounceRunnable)
                                mainHandler.postDelayed(unplugExitDebounceRunnable, 650L)
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }

    private lateinit var tapGestureDetector: GestureDetector

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        openedAtElapsedMs = SystemClock.elapsedRealtime()
        isPreviewMode = intent?.getBooleanExtra(EXTRA_IS_PREVIEW, false) ?: false

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val lp = window.attributes
            lp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = lp
        }

        micAnalyzer = MicAudioAnalyzer(
            context = this,
            bandCount = MicSpectrumView.BAR_COUNT
        ) { bands ->
            pagerAdapter.submitSpectrumBands(bands)
        }

        buildUi()
        configureImmersiveFullscreen()

        tapGestureDetector = GestureDetector(
            this,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                    if (!isTouchInsideVisibleHud(e)) {
                        toggleHudOverlay()
                    }
                    return true
                }
            }
        )

        ambientController = AmbientLightController(
            context = this,
            window = window
        ) { nightRed, _ ->
            isNightRedMode = nightRed
            updateHudAccentColors()
            pushDisplayState(refreshCalendar = false)
        }

        orientationTracker = PhysicalOrientationTracker(
            context = this,
            confirmDurationMs = 420L
        ) { pose ->
            when (pose) {
                PhysicalOrientationTracker.Pose.LANDSCAPE -> {
                    if (isPreviewMode) {
                        hasVisitedLandscapeInPreview = true
                    }
                }
                PhysicalOrientationTracker.Pose.PORTRAIT -> {
                    val pastGrace = SystemClock.elapsedRealtime() - openedAtElapsedMs >= 800L
                    if ((!isPreviewMode && pastGrace) ||
                        (isPreviewMode && hasVisitedLandscapeInPreview)
                    ) {
                        exitStandbyCleanly(isManualUserTap = false)
                    }
                }
                else -> Unit
            }
        }

        parseBatterySnapshot(readStickyBattery())
        refreshClockAndBurnIn(forceInitial = true)
        showHudBriefly(durationMs = if (isPreviewMode) 3500L else 2000L)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        isExiting = false
        openedAtElapsedMs = SystemClock.elapsedRealtime()
        isPreviewMode = intent.getBooleanExtra(EXTRA_IS_PREVIEW, false)
        hasVisitedLandscapeInPreview = false
        mainHandler.removeCallbacks(unplugExitDebounceRunnable)
        configureImmersiveFullscreen()
    }

    override fun onStart() {
        super.onStart()
        AppStateBus.isStandbyShowing = true
        AppStateBus.addStandbyDismissListener(dismissListener)
        registerBatteryReceiver()
        ambientController.start()
        orientationTracker.start()
        syncMicStateForCurrentPage()
        mainHandler.removeCallbacks(clockTickRunnable)
        clockTickRunnable.run()
    }

    override fun onResume() {
        super.onResume()
        AppStateBus.isStandbyShowing = true
        configureImmersiveFullscreen()
        syncMicStateForCurrentPage()
    }

    override fun onStop() {
        AppStateBus.isStandbyShowing = false
        AppStateBus.removeStandbyDismissListener(dismissListener)
        super.onStop()
        mainHandler.removeCallbacks(clockTickRunnable)
        mainHandler.removeCallbacks(unplugExitDebounceRunnable)
        micAnalyzer.stop()
        pagerAdapter.setSpectrumAnimationActive(false)
        ambientController.stop()
        orientationTracker.stop()
        unregisterBatteryReceiver()
    }

    override fun onDestroy() {
        AppStateBus.isStandbyShowing = false
        AppStateBus.removeStandbyDismissListener(dismissListener)
        micAnalyzer.stop()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            configureImmersiveFullscreen()
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        try {
            tapGestureDetector.onTouchEvent(ev)
        } catch (_: Throwable) {
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun syncMicStateForCurrentPage() {
        if (isExiting || !AppStateBus.isStandbyShowing) {
            micAnalyzer.stop()
            pagerAdapter.setSpectrumAnimationActive(false)
            return
        }
        val onMicPage = (viewPager.currentItem == StandbyPagerAdapter.PAGE_CLOCK_MIC_SPECTRUM)
        val hasPerm = UniversalPermissionHelper.isMicPermissionGranted(this)
        pushDisplayState(refreshCalendar = false)

        if (onMicPage) {
            pagerAdapter.setSpectrumAnimationActive(true)
            if (hasPerm) {
                micAnalyzer.start()
            } else {
                micAnalyzer.stop()
            }
        } else {
            micAnalyzer.stop()
            pagerAdapter.setSpectrumAnimationActive(false)
        }
    }

    private fun configureImmersiveFullscreen() {
        try {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            window.statusBarColor = Color.BLACK
            window.navigationBarColor = Color.BLACK
            val controller = WindowInsetsControllerCompat(window, window.decorView)
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } catch (_: Throwable) {
        }
    }

    private fun buildUi() {
        val rootFrame = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        shiftContainer = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            clipChildren = false
            clipToPadding = false
        }

        pagerAdapter = StandbyPagerAdapter(
            onRequestMicPermission = {
                requestMicPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        )
        viewPager = ViewPager2(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            adapter = pagerAdapter
            offscreenPageLimit = 1
            overScrollMode = View.OVER_SCROLL_NEVER
            setPageTransformer { page, position ->
                val absPos = abs(position).coerceAtMost(1f)
                page.alpha = 1f - absPos * 0.42f
                val scale = 1f - absPos * 0.04f
                page.scaleX = scale
                page.scaleY = scale
            }
            registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
                override fun onPageSelected(position: Int) {
                    AppPrefs.setLastPageIndex(this@StandbyActivity, position)
                    updatePageDots(position)
                    syncMicStateForCurrentPage()
                    showHudBriefly(1800L)
                }
            })
        }

        val savedPage = AppPrefs.getLastPageIndex(this)
            .coerceIn(0, StandbyPagerAdapter.TOTAL_PAGE_COUNT - 1)
        viewPager.setCurrentItem(savedPage, false)
        shiftContainer.addView(viewPager)

        hudOverlayBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pillBackground("#CC151820", "#33FFFFFF")
            setPadding(dp(16f), dp(8f), dp(14f), dp(8f))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply {
                topMargin = dp(16f)
            }
        }

        dot0 = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8f), dp(8f)).apply {
                rightMargin = dp(6f)
            }
        }
        dot1 = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8f), dp(8f)).apply {
                rightMargin = dp(12f)
            }
        }

        val swipeHint = TextView(this).apply {
            text = "左右滑屏"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.parseColor("#B5BDCB"))
            setPadding(0, 0, dp(10f), 0)
        }

        btnCycleWaveColor = TextView(this).apply {
            val curTheme = AppPrefs.getWaveColorTheme(this@StandbyActivity)
            text = "波纹颜色"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            setTextColor(Color.parseColor(curTheme.previewColorHex))
            background = pillBackground("#24FFFFFF", "#44FFFFFF")
            setPadding(dp(11f), dp(5f), dp(11f), dp(5f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                rightMargin = dp(7f)
            }
            setOnClickListener {
                val nextTheme = WaveColorTheme.next(AppPrefs.getWaveColorTheme(this@StandbyActivity))
                AppPrefs.setWaveColorTheme(this@StandbyActivity, nextTheme)
                setTextColor(Color.parseColor(nextTheme.previewColorHex))
                Toast.makeText(
                    this@StandbyActivity,
                    "波纹配色：${nextTheme.displayName}",
                    Toast.LENGTH_SHORT
                ).show()
                pushDisplayState(refreshCalendar = false)
                showHudBriefly(3500L)
            }
        }

        btnToggleRedPreview = TextView(this).apply {
            text = "切换红光"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(Color.parseColor("#FF9F0A"))
            background = pillBackground("#26FF9F0A", "#55FF9F0A")
            setPadding(dp(12f), dp(5f), dp(12f), dp(5f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                rightMargin = dp(8f)
            }
            setOnClickListener {
                val nowRed = ambientController.toggleManualRedPreview()
                text = if (nowRed) "恢复日间" else "切换红光"
                showHudBriefly(3500L)
            }
        }

        val btnExit = TextView(this).apply {
            text = if (isPreviewMode) "退出预览" else "退出待机"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(Color.WHITE)
            background = pillBackground("#33FF3B30", "#66FF3B30")
            setPadding(dp(12f), dp(5f), dp(12f), dp(5f))
            setOnClickListener {
                exitStandbyCleanly(isManualUserTap = true)
            }
        }

        hudOverlayBar.addView(dot0)
        hudOverlayBar.addView(dot1)
        hudOverlayBar.addView(swipeHint)
        hudOverlayBar.addView(btnCycleWaveColor)
        hudOverlayBar.addView(btnToggleRedPreview)
        hudOverlayBar.addView(btnExit)

        rootFrame.addView(shiftContainer)
        rootFrame.addView(hudOverlayBar)
        setContentView(rootFrame)

        updatePageDots(savedPage)
    }

    private fun refreshClockAndBurnIn(forceInitial: Boolean = false) {
        val cal = Calendar.getInstance()
        val minuteOfYear = cal.get(Calendar.DAY_OF_YEAR) * 1440 +
            cal.get(Calendar.HOUR_OF_DAY) * 60 +
            cal.get(Calendar.MINUTE)
        val dayOfYear = cal.get(Calendar.DAY_OF_YEAR)

        val dayChanged = forceInitial || (dayOfYear != lastDayOfYear)
        lastDayOfYear = dayOfYear

        if (!forceInitial && minuteOfYear != lastMinuteOfYear) {
            lastMinuteOfYear = minuteOfYear
            stepBurnInPixelShift()
        } else if (forceInitial) {
            lastMinuteOfYear = minuteOfYear
        }

        pushDisplayState(refreshCalendar = dayChanged)
    }

    private fun stepBurnInPixelShift() {
        burnInStepIndex = (burnInStepIndex + 1) % burnInOrbitDp.size
        val (dxDp, dyDp) = burnInOrbitDp[burnInStepIndex]
        val density = resources.displayMetrics.density
        shiftContainer.animate()
            .translationX(dxDp * density)
            .translationY(dyDp * density)
            .setDuration(700L)
            .start()
    }

    private fun pushDisplayState(refreshCalendar: Boolean) {
        val now = Date()
        pagerAdapter.updateState(
            StandbyPagerAdapter.DisplayState(
                timeText = ClockFormatter.formatTime(this, now),
                dateWeekText = ClockFormatter.formatDateWeek(now),
                batteryPct = batteryPct,
                isWirelessCharging = isWirelessCharging,
                isAnyCharging = isAnyCharging,
                isNightRedMode = isNightRedMode,
                isMicPermGranted = UniversalPermissionHelper.isMicPermissionGranted(this),
                waveColorTheme = AppPrefs.getWaveColorTheme(this),
                showAdCardPreview = AppPrefs.isAdPreviewEnabled(this)
            ),
            refreshCalendar = refreshCalendar
        )
    }

    private fun parseBatterySnapshot(intent: Intent?) {
        if (intent == null) return
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (level >= 0 && scale > 0) {
            batteryPct = ((level * 100f) / scale.toFloat()).toInt().coerceIn(0, 100)
        }
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        isWirelessCharging = (plugged and BatteryManager.BATTERY_PLUGGED_WIRELESS) != 0
        isAnyCharging = plugged != 0
    }

    private fun readStickyBattery(): Intent? {
        return try {
            registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } catch (_: Throwable) {
            null
        }
    }

    private fun isCurrentlyTargetCharging(): Boolean =
        AppPrefs.isTargetCharging(this, readStickyBattery())

    private fun registerBatteryReceiver() {
        if (batteryReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(batteryReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                registerReceiver(batteryReceiver, filter)
            }
            batteryReceiverRegistered = true
        } catch (_: Throwable) {
        }
    }

    private fun unregisterBatteryReceiver() {
        if (!batteryReceiverRegistered) return
        try {
            unregisterReceiver(batteryReceiver)
        } catch (_: Throwable) {
        }
        batteryReceiverRegistered = false
    }

    private fun toggleHudOverlay() {
        if (hudOverlayBar.visibility == View.VISIBLE && hudOverlayBar.alpha > 0.2f) {
            mainHandler.removeCallbacks(hideHudRunnable)
            hideHudRunnable.run()
        } else {
            showHudBriefly(3500L)
        }
    }

    private fun showHudBriefly(durationMs: Long) {
        mainHandler.removeCallbacks(hideHudRunnable)
        hudOverlayBar.animate().cancel()
        hudOverlayBar.visibility = View.VISIBLE
        hudOverlayBar.alpha = 1f
        mainHandler.postDelayed(hideHudRunnable, durationMs)
    }

    private fun isTouchInsideVisibleHud(e: MotionEvent): Boolean {
        if (hudOverlayBar.visibility != View.VISIBLE || hudOverlayBar.alpha < 0.2f) return false
        val loc = IntArray(2)
        hudOverlayBar.getLocationOnScreen(loc)
        val x = e.rawX
        val y = e.rawY
        return x >= loc[0] && x <= loc[0] + hudOverlayBar.width &&
            y >= loc[1] && y <= loc[1] + hudOverlayBar.height
    }

    private fun updatePageDots(selectedIndex: Int) {
        val activeColor = if (isNightRedMode) "#E62E25" else "#FF9F0A"
        val idleColor = if (isNightRedMode) "#4D8A1E18" else "#4DFFFFFF"
        dot0.background = circleDrawable(if (selectedIndex == 0) activeColor else idleColor)
        dot1.background = circleDrawable(if (selectedIndex == 1) activeColor else idleColor)
    }

    private fun updateHudAccentColors() {
        updatePageDots(viewPager.currentItem)
        btnToggleRedPreview.text = if (isNightRedMode) "恢复日间" else "切换红光"
    }

    private fun exitStandbyCleanly(isManualUserTap: Boolean) {
        if (isExiting) return
        isExiting = true
        AppStateBus.isStandbyShowing = false
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        micAnalyzer.stop()
        pagerAdapter.setSpectrumAnimationActive(false)
        orientationTracker.stop()
        if (isManualUserTap && !isPreviewMode) {
            StandbyMonitorService.markManualDismissInCurrentLandscape()
        }
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, android.R.anim.fade_out)
    }

    private fun pillBackground(fillHex: String, strokeHex: String): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(999f).toFloat()
            setColor(Color.parseColor(fillHex))
            setStroke(dp(1f), Color.parseColor(strokeHex))
        }

    private fun circleDrawable(colorHex: String): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(colorHex))
        }

    private fun dp(value: Float): Int =
        (value * resources.displayMetrics.density).toInt()
}

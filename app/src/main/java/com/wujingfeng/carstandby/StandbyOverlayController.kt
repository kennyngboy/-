package com.wujingfeng.carstandby

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.viewpager2.widget.ViewPager2
import java.util.Calendar
import java.util.Date
import kotlin.math.abs

/**
 * 后台全屏悬浮窗待机控制器（TYPE_APPLICATION_OVERLAY）：
 * 支持三页左右滑动（1.时间+日历  2.全屏超大时间  3.纯时间+底部MIC拾音跳动波柱），
 * 且严格仅在滑到第 3 页时开启麦克风拾音，切回前两页或退出时立即释放麦克风。
 */
class StandbyOverlayController(private val serviceContext: Context) {

    private val themedContext =
        ContextThemeWrapper(serviceContext, R.style.Theme_CarStandBy_Fullscreen)
    private val windowManager =
        serviceContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var rootOverlayView: OverlayRootFrame? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var shiftContainer: FrameLayout? = null
    private var viewPager: ViewPager2? = null
    private var pagerAdapter: StandbyPagerAdapter? = null
    private var hudOverlayBar: LinearLayout? = null
    private var dot0: View? = null
    private var dot1: View? = null
    private var btnCycleWaveColor: TextView? = null
    private var btnToggleRed: TextView? = null
    private var ambientController: AmbientLightController? = null
    private var micAnalyzer: MicAudioAnalyzer? = null

    private var isAttached = false
    private var isDismissing = false
    private var shownAtElapsedMs = 0L

    private var batteryPct = 85
    private var isWirelessCharging = false
    private var isAnyCharging = false
    private var isNightRedMode = false
    private var lastMinuteOfYear = -1
    private var lastDayOfYear = -1
    private var burnInStepIndex = 0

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

    private val clockTickRunnable = object : Runnable {
        override fun run() {
            if (!isAttached) return
            refreshClockAndBurnIn()
            val delay = 1000L - (System.currentTimeMillis() % 1000L)
            mainHandler.postDelayed(this, delay.coerceIn(200L, 1050L))
        }
    }

    private val hideHudRunnable = Runnable {
        val hud = hudOverlayBar ?: return@Runnable
        hud.animate()
            .alpha(0f)
            .setDuration(300L)
            .withEndAction { hud.visibility = View.GONE }
            .start()
    }

    val isShowing: Boolean
        get() = isAttached && !isDismissing

    val shownDurationMs: Long
        get() = if (isAttached) SystemClock.elapsedRealtime() - shownAtElapsedMs else 0L

    fun show(initialBatteryIntent: Intent?) {
        if (isAttached) return
        if (!UniversalPermissionHelper.isOverlayGranted(themedContext)) return

        isDismissing = false
        isNightRedMode = false
        lastMinuteOfYear = -1
        lastDayOfYear = -1
        shownAtElapsedMs = SystemClock.elapsedRealtime()

        parseBatterySnapshot(initialBatteryIntent)

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_INSET_DECOR or
                WindowManager.LayoutParams.FLAG_FULLSCREEN,
            PixelFormat.OPAQUE
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            screenOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        overlayParams = lp

        micAnalyzer = MicAudioAnalyzer(
            context = serviceContext,
            bandCount = MicSpectrumView.BAR_COUNT
        ) { bands ->
            pagerAdapter?.submitSpectrumBands(bands)
        }

        val builtRoot = buildOverlayViewHierarchy()
        rootOverlayView = builtRoot
        applyImmersiveSystemUiFlags(builtRoot)

        ambientController = AmbientLightController(
            context = themedContext,
            brightnessGetter = { overlayParams?.screenBrightness ?: -1f },
            brightnessApplier = { brightness ->
                val curRoot = rootOverlayView
                val curLp = overlayParams
                if (isAttached && !isDismissing && curRoot != null && curLp != null) {
                    curLp.screenBrightness = brightness
                    try {
                        windowManager.updateViewLayout(curRoot, curLp)
                    } catch (_: Throwable) {
                    }
                }
            },
            onNightRedStateChanged = { nightRed, _ ->
                isNightRedMode = nightRed
                updateHudAccentColors()
                pushDisplayState(refreshCalendar = false)
            }
        )

        try {
            builtRoot.alpha = 0f
            windowManager.addView(builtRoot, lp)
            isAttached = true
            AppStateBus.isStandbyShowing = true

            builtRoot.requestFocus()
            builtRoot.animate().alpha(1f).setDuration(240L).start()

            refreshClockAndBurnIn(forceInitial = true)
            ambientController?.start()
            syncMicStateForPage(viewPager?.currentItem ?: 0)
            mainHandler.removeCallbacks(clockTickRunnable)
            clockTickRunnable.run()
            showHudBriefly(2000L)
        } catch (_: Throwable) {
            cleanupDetachedState()
        }
    }

    fun onBatteryUpdated(batteryIntent: Intent?) {
        if (!isAttached) return
        parseBatterySnapshot(batteryIntent)
        pushDisplayState(refreshCalendar = false)
    }

    fun dismiss(isManualUserTap: Boolean) {
        if (!isAttached || isDismissing) return
        isDismissing = true
        if (isManualUserTap) {
            StandbyMonitorService.markManualDismissInCurrentLandscape()
        }

        mainHandler.removeCallbacks(clockTickRunnable)
        mainHandler.removeCallbacks(hideHudRunnable)
        micAnalyzer?.stop()
        pagerAdapter?.setSpectrumAnimationActive(false)
        ambientController?.stop()

        val view = rootOverlayView
        if (view != null) {
            view.animate()
                .alpha(0f)
                .setDuration(180L)
                .withEndAction {
                    removeOverlayViewNow()
                }
                .start()
        } else {
            removeOverlayViewNow()
        }
    }

    fun destroyImmediate() {
        mainHandler.removeCallbacksAndMessages(null)
        micAnalyzer?.stop()
        ambientController?.stop()
        removeOverlayViewNow()
    }

    private fun syncMicStateForPage(pageIndex: Int) {
        val isSpectrumPage = (pageIndex == StandbyPagerAdapter.PAGE_CLOCK_MIC_SPECTRUM)
        val hasPerm = UniversalPermissionHelper.isMicPermissionGranted(serviceContext)
        pushDisplayState(refreshCalendar = false)

        if (isAttached && !isDismissing && isSpectrumPage) {
            pagerAdapter?.setSpectrumAnimationActive(true)
            if (hasPerm) {
                micAnalyzer?.start()
            } else {
                micAnalyzer?.stop()
            }
        } else {
            micAnalyzer?.stop()
            pagerAdapter?.setSpectrumAnimationActive(false)
        }
    }

    private fun openMainToGrantMicPermission() {
        dismiss(isManualUserTap = false)
        try {
            val intent = Intent(serviceContext, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra(MainActivity.EXTRA_AUTO_REQUEST_MIC, true)
            }
            serviceContext.startActivity(intent)
        } catch (_: Throwable) {
        }
    }

    private fun removeOverlayViewNow() {
        val view = rootOverlayView
        if (view != null) {
            try {
                windowManager.removeViewImmediate(view)
            } catch (_: Throwable) {
                try {
                    windowManager.removeView(view)
                } catch (_: Throwable) {
                }
            }
        }
        cleanupDetachedState()
    }

    private fun cleanupDetachedState() {
        micAnalyzer?.stop()
        micAnalyzer = null
        isAttached = false
        isDismissing = false
        AppStateBus.isStandbyShowing = false
        rootOverlayView = null
        overlayParams = null
        shiftContainer = null
        viewPager = null
        pagerAdapter = null
        hudOverlayBar = null
        dot0 = null
        dot1 = null
        btnCycleWaveColor = null
        btnToggleRed = null
        ambientController = null
    }

    private fun buildOverlayViewHierarchy(): OverlayRootFrame {
        lateinit var tapDetector: GestureDetector

        val root = OverlayRootFrame(
            context = themedContext,
            onBackKeyPressed = {
                dismiss(isManualUserTap = true)
            },
            onDispatchTouch = { ev ->
                try {
                    tapDetector.onTouchEvent(ev)
                } catch (_: Throwable) {
                }
            }
        ).apply {
            setBackgroundColor(Color.BLACK)
            isFocusable = true
            isFocusableInTouchMode = true
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        tapDetector = GestureDetector(
            themedContext,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                    if (!isTouchInsideVisibleHud(e)) {
                        toggleHudOverlay()
                    }
                    return true
                }
            }
        )

        val shift = FrameLayout(themedContext).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            clipChildren = false
            clipToPadding = false
        }
        shiftContainer = shift

        val adapter = StandbyPagerAdapter(
            onRequestMicPermission = {
                openMainToGrantMicPermission()
            }
        )
        pagerAdapter = adapter

        val pager = ViewPager2(themedContext).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            this.adapter = adapter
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
                    AppPrefs.setLastPageIndex(themedContext, position)
                    updatePageDots(position)
                    syncMicStateForPage(position)
                    showHudBriefly(1800L)
                }
            })
        }
        val savedPage = AppPrefs.getLastPageIndex(themedContext)
            .coerceIn(0, StandbyPagerAdapter.TOTAL_PAGE_COUNT - 1)
        pager.setCurrentItem(savedPage, false)
        viewPager = pager
        shift.addView(pager)

        val hud = LinearLayout(themedContext).apply {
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
        hudOverlayBar = hud

        val d0 = View(themedContext).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8f), dp(8f)).apply {
                rightMargin = dp(6f)
            }
        }
        val d1 = View(themedContext).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8f), dp(8f)).apply {
                rightMargin = dp(12f)
            }
        }
        dot0 = d0
        dot1 = d1

        val swipeHint = TextView(themedContext).apply {
            text = "左右滑屏"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.parseColor("#B5BDCB"))
            setPadding(0, 0, dp(10f), 0)
        }

        val btnColor = TextView(themedContext).apply {
            val curTheme = AppPrefs.getWaveColorTheme(themedContext)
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
                val nextTheme = WaveColorTheme.next(AppPrefs.getWaveColorTheme(themedContext))
                AppPrefs.setWaveColorTheme(themedContext, nextTheme)
                setTextColor(Color.parseColor(nextTheme.previewColorHex))
                pushDisplayState(refreshCalendar = false)
                showHudBriefly(3500L)
            }
        }
        btnCycleWaveColor = btnColor

        val btnRed = TextView(themedContext).apply {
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
                val nowRed = ambientController?.toggleManualRedPreview() ?: false
                text = if (nowRed) "恢复日间" else "切换红光"
                showHudBriefly(3500L)
            }
        }
        btnToggleRed = btnRed

        val btnExit = TextView(themedContext).apply {
            text = "退出待机"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(Color.WHITE)
            background = pillBackground("#33FF3B30", "#66FF3B30")
            setPadding(dp(12f), dp(5f), dp(12f), dp(5f))
            setOnClickListener {
                dismiss(isManualUserTap = true)
            }
        }

        hud.addView(d0)
        hud.addView(d1)
        hud.addView(swipeHint)
        hud.addView(btnColor)
        hud.addView(btnRed)
        hud.addView(btnExit)

        root.addView(shift)
        root.addView(hud)

        updatePageDots(savedPage)
        return root
    }

    private fun applyImmersiveSystemUiFlags(view: View) {
        @Suppress("DEPRECATION")
        view.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            )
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
        val shift = shiftContainer ?: return
        burnInStepIndex = (burnInStepIndex + 1) % burnInOrbitDp.size
        val (dxDp, dyDp) = burnInOrbitDp[burnInStepIndex]
        val density = themedContext.resources.displayMetrics.density
        shift.animate()
            .translationX(dxDp * density)
            .translationY(dyDp * density)
            .setDuration(700L)
            .start()
    }

    private fun pushDisplayState(refreshCalendar: Boolean) {
        val now = Date()
        pagerAdapter?.updateState(
            StandbyPagerAdapter.DisplayState(
                timeText = ClockFormatter.formatTime(themedContext, now),
                dateWeekText = ClockFormatter.formatDateWeek(now),
                batteryPct = batteryPct,
                isWirelessCharging = isWirelessCharging,
                isAnyCharging = isAnyCharging,
                isNightRedMode = isNightRedMode,
                isMicPermGranted = UniversalPermissionHelper.isMicPermissionGranted(serviceContext),
                waveColorTheme = AppPrefs.getWaveColorTheme(themedContext),
                showAdCardPreview = AppPrefs.isAdPreviewEnabled(themedContext)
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

    private fun toggleHudOverlay() {
        val hud = hudOverlayBar ?: return
        if (hud.visibility == View.VISIBLE && hud.alpha > 0.2f) {
            mainHandler.removeCallbacks(hideHudRunnable)
            hideHudRunnable.run()
        } else {
            showHudBriefly(3500L)
        }
    }

    private fun showHudBriefly(durationMs: Long) {
        val hud = hudOverlayBar ?: return
        mainHandler.removeCallbacks(hideHudRunnable)
        hud.animate().cancel()
        hud.visibility = View.VISIBLE
        hud.alpha = 1f
        mainHandler.postDelayed(hideHudRunnable, durationMs)
    }

    private fun isTouchInsideVisibleHud(e: MotionEvent): Boolean {
        val hud = hudOverlayBar ?: return false
        if (hud.visibility != View.VISIBLE || hud.alpha < 0.2f) return false
        val loc = IntArray(2)
        hud.getLocationOnScreen(loc)
        val x = e.rawX
        val y = e.rawY
        return x >= loc[0] && x <= loc[0] + hud.width &&
            y >= loc[1] && y <= loc[1] + hud.height
    }

    private fun updatePageDots(selectedIndex: Int) {
        val activeColor = if (isNightRedMode) "#E62E25" else "#FF9F0A"
        val idleColor = if (isNightRedMode) "#4D8A1E18" else "#4DFFFFFF"
        dot0?.background = circleDrawable(if (selectedIndex == 0) activeColor else idleColor)
        dot1?.background = circleDrawable(if (selectedIndex == 1) activeColor else idleColor)
    }

    private fun updateHudAccentColors() {
        updatePageDots(viewPager?.currentItem ?: 0)
        btnToggleRed?.text = if (isNightRedMode) "恢复日间" else "切换红光"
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
        (value * themedContext.resources.displayMetrics.density).toInt()

    private class OverlayRootFrame(
        context: Context,
        private val onBackKeyPressed: () -> Unit,
        private val onDispatchTouch: (MotionEvent) -> Unit
    ) : FrameLayout(context) {

        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            onDispatchTouch(ev)
            return super.dispatchTouchEvent(ev)
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                onBackKeyPressed()
                return true
            }
            return super.dispatchKeyEvent(event)
        }

        override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
            super.onWindowFocusChanged(hasWindowFocus)
            if (hasWindowFocus) {
                @Suppress("DEPRECATION")
                systemUiVisibility = (
                    SYSTEM_UI_FLAG_LAYOUT_STABLE or
                        SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                        SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                        SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                        SYSTEM_UI_FLAG_FULLSCREEN or
                        SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    )
            }
        }
    }
}

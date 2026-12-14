package com.wujingfeng.carstandby

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.widget.TextViewCompat
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 车载待机简洁双页左右滑动视图适配器（v2.3.0）：
 * - 第 0 页（第 1 页）：「时间 + 日历」左右分屏布局（左：超大纯白时间 + 暖橙日期星期 + 电量；右：当月红圈日历卡片）
 * - 第 1 页（第 2 页）：顶部居中显示日期星期与电量 + 中间居中适中尺寸时间 + 底部 MIC 实时拾音跳动波柱（少量大声波峰直接穿透时间字体内部）
 */
class StandbyPagerAdapter(
    private val onRequestMicPermission: (() -> Unit)? = null
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    companion object {
        const val PAGE_SPLIT_CLOCK_CALENDAR = 0
        const val PAGE_CLOCK_MIC_SPECTRUM = 1
        const val TOTAL_PAGE_COUNT = 2
    }

    data class DisplayState(
        val timeText: String = "12:00",
        val dateWeekText: String = "12月8日  星期二",
        val batteryPct: Int = 85,
        val isWirelessCharging: Boolean = false,
        val isAnyCharging: Boolean = false,
        val isNightRedMode: Boolean = false,
        val isMicPermGranted: Boolean = true,
        val waveColorTheme: WaveColorTheme = WaveColorTheme.AMBER_GOLD,
        val showAdCardPreview: Boolean = true
    )

    private var state = DisplayState()
    private var spectrumActive = false
    private val activeHolders = LinkedHashSet<BindablePage>()

    interface BindablePage {
        fun bind(state: DisplayState, refreshCalendar: Boolean)
        fun onSpectrumBands(bands: FloatArray) {}
        fun onSpectrumActiveChanged(active: Boolean) {}
    }

    fun updateState(newState: DisplayState, refreshCalendar: Boolean = false) {
        state = newState
        for (holder in activeHolders) {
            holder.bind(state, refreshCalendar)
        }
    }

    fun submitSpectrumBands(bands: FloatArray) {
        for (holder in activeHolders) {
            holder.onSpectrumBands(bands)
        }
    }

    fun setSpectrumAnimationActive(active: Boolean) {
        spectrumActive = active
        for (holder in activeHolders) {
            holder.onSpectrumActiveChanged(active)
        }
    }

    override fun getItemCount(): Int = TOTAL_PAGE_COUNT

    override fun getItemViewType(position: Int): Int = position

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val ctx = parent.context
        return if (viewType == PAGE_SPLIT_CLOCK_CALENDAR) {
            SplitClockCalendarHolder(ctx)
        } else {
            ClockMicSpectrumHolder(ctx, onRequestMicPermission)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        if (holder is BindablePage) {
            activeHolders.add(holder)
            holder.bind(state, refreshCalendar = true)
            holder.onSpectrumActiveChanged(spectrumActive)
        }
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        super.onViewRecycled(holder)
        if (holder is BindablePage) {
            holder.onSpectrumActiveChanged(false)
            activeHolders.remove(holder)
        }
    }

    /**
     * 第 1 页：左右分屏（左侧超大时间 + 暖橙色日期星期 + 电量；右侧简洁当月日历卡片）
     */
    private class SplitClockCalendarHolder(context: Context) :
        RecyclerView.ViewHolder(buildRoot(context)), BindablePage {

        private val root = itemView as LinearLayout
        private val clockView: AppCompatTextView = root.findViewWithTag("split_clock")
        private val dateView: AppCompatTextView = root.findViewWithTag("split_date")
        private val batteryView: BatteryBadgeView = root.findViewWithTag("split_battery")
        private val calendarView: MonthCalendarView = root.findViewWithTag("split_calendar")

        override fun bind(state: DisplayState, refreshCalendar: Boolean) {
            clockView.text = state.timeText
            dateView.text = state.dateWeekText

            if (state.isNightRedMode) {
                clockView.setTextColor(Color.parseColor("#E62E25"))
                dateView.setTextColor(Color.parseColor("#B8241D"))
            } else {
                clockView.setTextColor(Color.WHITE)
                dateView.setTextColor(Color.parseColor("#FF9F0A"))
            }

            batteryView.setNightRedMode(state.isNightRedMode)
            batteryView.updateState(state.batteryPct, state.isWirelessCharging, state.isAnyCharging)

            calendarView.setNightRedMode(state.isNightRedMode)
            if (refreshCalendar) {
                calendarView.refreshDate()
            }
        }

        companion object {
            private fun buildRoot(ctx: Context): View {
                val density = ctx.resources.displayMetrics.density
                fun dp(v: Float) = (v * density).toInt()

                val container = LinearLayout(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    orientation = LinearLayout.HORIZONTAL
                    weightSum = 100f
                    setPadding(dp(28f), dp(22f), dp(28f), dp(22f))
                    clipToPadding = false
                }

                val leftCol = LinearLayout(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        54f
                    )
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(6f), dp(8f), dp(18f), dp(8f))
                }

                val clockTv = AppCompatTextView(ctx).apply {
                    tag = "split_clock"
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        0,
                        1f
                    )
                    maxLines = 1
                    includeFontPadding = false
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    fontFeatureSettings = "tnum"
                    letterSpacing = -0.025f
                    setTextColor(Color.WHITE)
                }
                TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                    clockTv,
                    52,
                    168,
                    2,
                    TypedValue.COMPLEX_UNIT_SP
                )

                val dateTv = AppCompatTextView(ctx).apply {
                    tag = "split_date"
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = dp(2f)
                        bottomMargin = dp(12f)
                    }
                    maxLines = 1
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setTextColor(Color.parseColor("#FF9F0A"))
                }

                val batteryBadge = BatteryBadgeView(ctx).apply {
                    tag = "split_battery"
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        dp(34f)
                    ).apply {
                        bottomMargin = dp(4f)
                    }
                }

                leftCol.addView(clockTv)
                leftCol.addView(dateTv)
                leftCol.addView(batteryBadge)

                val rightCol = LinearLayout(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        46f
                    )
                    setPadding(dp(8f), dp(2f), dp(2f), dp(2f))
                }

                val calendar = MonthCalendarView(ctx).apply {
                    tag = "split_calendar"
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }
                rightCol.addView(calendar)

                container.addView(leftCol)
                container.addView(rightCol)
                return container
            }
        }
    }

    /**
     * 第 2 页：顶部日期星期与电量 + 中间适中尺寸时间 + 底部 MIC 拾音跳动波柱（少量大声波纹穿透时间字体）
     */
    private class ClockMicSpectrumHolder(
        context: Context,
        onRequestMicPermission: (() -> Unit)?
    ) : RecyclerView.ViewHolder(buildRoot(context)), BindablePage {

        private val root = itemView as LinearLayout
        private val topDateView: AppCompatTextView = root.findViewWithTag("page2_top_date")
        private val topDotView: AppCompatTextView = root.findViewWithTag("page2_top_dot")
        private val topBatteryView: BatteryBadgeView = root.findViewWithTag("page2_top_battery")
        private val stageSpectrumView: MicSpectrumView = root.findViewWithTag("page2_stage")
        private val adCardView: NativeAdCardView = root.findViewWithTag("page2_ad_card")
        private var adDismissedForSession = false

        init {
            stageSpectrumView.onRequestMicPermissionClick = onRequestMicPermission
            stageSpectrumView.onClockBaselineLayout = { baselineY, digitVisualHeight, viewWidth ->
                val lp = adCardView.layoutParams as? FrameLayout.LayoutParams
                if (lp != null && adCardView.visibility == View.VISIBLE) {
                    val density = root.resources.displayMetrics.density
                    val targetH = (digitVisualHeight * 1.12f).toInt()
                        .coerceIn((88f * density).toInt(), (132f * density).toInt())
                    val targetW = (viewWidth * 0.45f).toInt()
                        .coerceAtLeast((280f * density).toInt())
                    val targetTop = (baselineY - targetH).coerceAtLeast((8f * density).toInt())
                    val targetRight = (viewWidth * 0.045f).toInt()
                    if (lp.width != targetW || lp.height != targetH ||
                        lp.topMargin != targetTop || lp.rightMargin != targetRight
                    ) {
                        lp.width = targetW
                        lp.height = targetH
                        lp.topMargin = targetTop
                        lp.rightMargin = targetRight
                        adCardView.layoutParams = lp
                    }
                }
            }
            adCardView.onCloseAdClicked = {
                adDismissedForSession = true
                adCardView.visibility = View.GONE
                stageSpectrumView.setClockAlignLeftForAd(false)
            }
        }

        override fun bind(state: DisplayState, refreshCalendar: Boolean) {
            topDateView.text = state.dateWeekText
            if (state.isNightRedMode) {
                topDateView.setTextColor(Color.parseColor("#B8241D"))
                topDotView.setTextColor(Color.parseColor("#6E1712"))
            } else {
                topDateView.setTextColor(Color.parseColor("#FF9F0A"))
                topDotView.setTextColor(Color.parseColor("#555D6E"))
            }

            topBatteryView.setNightRedMode(state.isNightRedMode)
            topBatteryView.updateState(
                state.batteryPct,
                state.isWirelessCharging,
                state.isAnyCharging
            )

            // 夜间暗红光模式下自动隐藏高亮广告卡片，保障驾驶安全；日间开启预览且未手动关闭时展示在时间右侧
            val shouldShowAd = state.showAdCardPreview && !state.isNightRedMode && !adDismissedForSession
            adCardView.visibility = if (shouldShowAd) View.VISIBLE else View.GONE
            stageSpectrumView.setClockAlignLeftForAd(shouldShowAd)

            stageSpectrumView.setTimeText(state.timeText)
            stageSpectrumView.setWaveColorTheme(state.waveColorTheme)
            stageSpectrumView.setNightRedMode(state.isNightRedMode)
            stageSpectrumView.setMicPermissionState(state.isMicPermGranted)
        }

        override fun onSpectrumBands(bands: FloatArray) {
            stageSpectrumView.submitSpectrumBands(bands)
        }

        override fun onSpectrumActiveChanged(active: Boolean) {
            if (active) {
                stageSpectrumView.startRenderLoop()
            } else {
                stageSpectrumView.stopRenderLoop()
            }
        }

        companion object {
            private fun buildRoot(ctx: Context): View {
                val density = ctx.resources.displayMetrics.density
                fun dp(v: Float) = (v * density).toInt()

                val container = LinearLayout(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(26f), dp(18f), dp(26f), dp(10f))
                    clipToPadding = false
                }

                // 顶部栏：日期星期 + 分隔圆点 + 实时无线充电电量
                val topHeaderBar = LinearLayout(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = dp(4f)
                    }
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }

                val dateTv = AppCompatTextView(ctx).apply {
                    tag = "page2_top_date"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setTextColor(Color.parseColor("#FF9F0A"))
                }

                val dotTv = AppCompatTextView(ctx).apply {
                    tag = "page2_top_dot"
                    text = "   ·   "
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                    setTextColor(Color.parseColor("#555D6E"))
                }

                val batteryBadge = BatteryBadgeView(ctx).apply {
                    tag = "page2_top_battery"
                    layoutParams = LinearLayout.LayoutParams(
                        dp(215f),
                        dp(30f)
                    )
                }

                topHeaderBar.addView(dateTv)
                topHeaderBar.addView(dotTv)
                topHeaderBar.addView(batteryBadge)

                // 中下部一体式舞台：底层是时间 + 底部拾音穿透波柱，右侧上方叠加圆角横版广告卡片
                val stageContainer = FrameLayout(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        0,
                        1f
                    )
                    clipChildren = false
                }

                val stageView = MicSpectrumView(ctx).apply {
                    tag = "page2_stage"
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }

                val adCard = NativeAdCardView(ctx).apply {
                    tag = "page2_ad_card"
                    layoutParams = FrameLayout.LayoutParams(
                        dp(336f),
                        dp(116f),
                        Gravity.TOP or Gravity.END
                    ).apply {
                        topMargin = dp(24f)
                        rightMargin = dp(18f)
                    }
                }

                stageContainer.addView(stageView)
                stageContainer.addView(adCard)

                container.addView(topHeaderBar)
                container.addView(stageContainer)
                return container
            }
        }
    }
}

object ClockFormatter {
    private val fmt24 = SimpleDateFormat("HH:mm", Locale.CHINA)
    private val fmt12 = SimpleDateFormat("hh:mm", Locale.CHINA)
    private val fmtDateWeek = SimpleDateFormat("M月d日  EEEE", Locale.CHINA)

    fun formatTime(context: Context, now: Date = Date()): String {
        val use24 = DateFormat.is24HourFormat(context)
        return if (use24) fmt24.format(now) else fmt12.format(now)
    }

    fun formatDateWeek(now: Date = Date()): String = fmtDateWeek.format(now)
}

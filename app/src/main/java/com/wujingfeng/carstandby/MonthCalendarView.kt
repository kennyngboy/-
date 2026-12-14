package com.wujingfeng.carstandby

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import java.util.Calendar
import kotlin.math.min

/**
 * 车载待机右侧简洁当月日历卡片：
 * - 纯黑 OLED 融合暗色卡片底板，极低发光面积
 * - 红色实心圆圈醒目标出“今天”
 * - 支持日间高对比模式 & 夜间护眼暗红光模式无缝切换
 */
class MonthCalendarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var nightRedMode: Boolean = false

    private var currentYear: Int = 2026
    private var currentMonthZeroBased: Int = 0
    private var todayDayOfMonth: Int = 1
    private var firstDayWeekOffset: Int = 0
    private var daysInMonth: Int = 30

    private val cardRect = RectF()
    private val cardFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val cardStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.2f)
    }
    private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
    }
    private val monthTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        textAlign = Paint.Align.LEFT
    }
    private val monthTagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textAlign = Paint.Align.RIGHT
    }
    private val weekHeaderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val dayTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
        fontFeatureSettings = "tnum"
    }
    private val weekendTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
        fontFeatureSettings = "tnum"
    }
    private val todayTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        textAlign = Paint.Align.CENTER
        fontFeatureSettings = "tnum"
    }
    private val todayCirclePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val todayRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
    }

    private val weekHeaders = arrayOf("日", "一", "二", "三", "四", "五", "六")

    init {
        refreshDate()
        applyThemeColors()
    }

    fun setNightRedMode(enabled: Boolean) {
        if (nightRedMode != enabled) {
            nightRedMode = enabled
            applyThemeColors()
            invalidate()
        }
    }

    fun refreshDate() {
        val now = Calendar.getInstance()
        val year = now.get(Calendar.YEAR)
        val month = now.get(Calendar.MONTH)
        val day = now.get(Calendar.DAY_OF_MONTH)

        if (year == currentYear && month == currentMonthZeroBased && day == todayDayOfMonth && daysInMonth > 0) {
            // 仍处于同一天，确保初始状态已计算
        }

        currentYear = year
        currentMonthZeroBased = month
        todayDayOfMonth = day

        val firstOfMonth = (now.clone() as Calendar).apply {
            set(Calendar.DAY_OF_MONTH, 1)
        }
        // Calendar.SUNDAY == 1 -> offset 0
        firstDayWeekOffset = (firstOfMonth.get(Calendar.DAY_OF_WEEK) - Calendar.SUNDAY + 7) % 7
        daysInMonth = firstOfMonth.getActualMaximum(Calendar.DAY_OF_MONTH)
        invalidate()
    }

    private fun applyThemeColors() {
        if (nightRedMode) {
            cardFillPaint.color = Color.parseColor("#060101")
            cardStrokePaint.color = Color.parseColor("#2A0908")
            dividerPaint.color = Color.parseColor("#220706")
            monthTitlePaint.color = Color.parseColor("#E62E25")
            monthTagPaint.color = Color.parseColor("#99201A")
            weekHeaderPaint.color = Color.parseColor("#8F1E18")
            dayTextPaint.color = Color.parseColor("#D92B22")
            weekendTextPaint.color = Color.parseColor("#9E2019")
            todayCirclePaint.color = Color.parseColor("#CC2219")
            todayRingPaint.color = Color.parseColor("#FF453A")
            todayTextPaint.color = Color.parseColor("#050000")
        } else {
            cardFillPaint.color = Color.parseColor("#0C0E13")
            cardStrokePaint.color = Color.parseColor("#1D202B")
            dividerPaint.color = Color.parseColor("#1B1E28")
            monthTitlePaint.color = Color.parseColor("#FF9F0A")
            monthTagPaint.color = Color.parseColor("#7D8597")
            weekHeaderPaint.color = Color.parseColor("#8A92A3")
            dayTextPaint.color = Color.parseColor("#F2F4F8")
            weekendTextPaint.color = Color.parseColor("#9DA5B4")
            todayCirclePaint.color = Color.parseColor("#FF3B30")
            todayRingPaint.color = Color.parseColor("#4DFF3B30")
            todayTextPaint.color = Color.parseColor("#FFFFFF")
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 10f || h <= 10f) return

        val inset = dp(2f)
        cardRect.set(inset, inset, w - inset, h - inset)
        val corner = dp(26f)
        canvas.drawRoundRect(cardRect, corner, corner, cardFillPaint)
        canvas.drawRoundRect(cardRect, corner, corner, cardStrokePaint)

        val padH = w * 0.068f
        val padTop = h * 0.082f
        val padBottom = h * 0.062f

        val contentLeft = padH
        val contentRight = w - padH
        val contentWidth = contentRight - contentLeft

        // 1. 顶部月份标题（如 "12月" + 年份角标）
        val headerHeight = h * 0.14f
        monthTitlePaint.textSize = min(headerHeight * 0.72f, contentWidth * 0.12f)
        monthTagPaint.textSize = monthTitlePaint.textSize * 0.56f

        val titleBaseline = padTop + monthTitlePaint.textSize * 0.82f
        val monthTitle = "${currentMonthZeroBased + 1}月"
        canvas.drawText(monthTitle, contentLeft + dp(4f), titleBaseline, monthTitlePaint)
        canvas.drawText("${currentYear}年", contentRight - dp(4f), titleBaseline, monthTagPaint)

        val dividerY = padTop + headerHeight
        canvas.drawLine(contentLeft, dividerY, contentRight, dividerY, dividerPaint)

        // 2. 星期表头行
        val gridTop = dividerY + h * 0.03f
        val gridBottom = h - padBottom
        val totalCells = firstDayWeekOffset + daysInMonth
        val rowCount = ((totalCells + 6) / 7).coerceAtLeast(5)
        // 总行数 = 1（星期行） + rowCount（日期行）
        val colWidth = contentWidth / 7f
        val weekHeaderRowHeight = (gridBottom - gridTop) * 0.155f
        val dayRowHeight = ((gridBottom - gridTop) - weekHeaderRowHeight) / rowCount.toFloat()

        weekHeaderPaint.textSize = min(weekHeaderRowHeight * 0.58f, colWidth * 0.42f)
        val weekHeaderCenterY = gridTop + weekHeaderRowHeight * 0.5f
        val weekHeaderBaseline = weekHeaderCenterY - (weekHeaderPaint.descent() + weekHeaderPaint.ascent()) / 2f

        for (col in 0 until 7) {
            val cx = contentLeft + colWidth * (col + 0.5f)
            canvas.drawText(weekHeaders[col], cx, weekHeaderBaseline, weekHeaderPaint)
        }

        // 3. 当月日期网格 + 今天红色圆圈高亮
        val cellMinSide = min(colWidth, dayRowHeight)
        val dayFontSize = cellMinSide * 0.47f
        dayTextPaint.textSize = dayFontSize
        weekendTextPaint.textSize = dayFontSize
        todayTextPaint.textSize = dayFontSize * 1.03f

        val circleRadius = cellMinSide * 0.40f

        for (day in 1..daysInMonth) {
            val index = firstDayWeekOffset + (day - 1)
            val row = index / 7
            val col = index % 7

            val cx = contentLeft + colWidth * (col + 0.5f)
            val cy = gridTop + weekHeaderRowHeight + dayRowHeight * (row + 0.5f)

            val isToday = (day == todayDayOfMonth)
            val isWeekend = (col == 0 || col == 6)

            if (isToday) {
                canvas.drawCircle(cx, cy, circleRadius, todayCirclePaint)
                canvas.drawCircle(cx, cy, circleRadius + dp(2f), todayRingPaint)
                val baseline = cy - (todayTextPaint.descent() + todayTextPaint.ascent()) / 2f
                canvas.drawText(day.toString(), cx, baseline, todayTextPaint)
            } else {
                val paint = if (isWeekend) weekendTextPaint else dayTextPaint
                val baseline = cy - (paint.descent() + paint.ascent()) / 2f
                canvas.drawText(day.toString(), cx, baseline, paint)
            }
        }
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
}

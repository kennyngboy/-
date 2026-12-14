package com.wujingfeng.carstandby

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View

/**
 * 车载待机左下角电量与无线充电状态指示器：
 * 自定义绘制圆角电池图标 + 电量进度条 + 无线闪电符号 + 大号电量文字。
 */
class BatteryBadgeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var batteryPct: Int = 85
    private var isWirelessCharging: Boolean = false
    private var isAnyCharging: Boolean = false
    private var nightRedMode: Boolean = false

    private val bodyRect = RectF()
    private val fillRect = RectF()
    private val capRect = RectF()
    private val boltPath = Path()

    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.8f)
    }
    private val capPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val boltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        fontFeatureSettings = "tnum"
        textAlign = Paint.Align.LEFT
    }

    fun updateState(levelPct: Int, wirelessCharging: Boolean, anyCharging: Boolean) {
        val clamped = levelPct.coerceIn(0, 100)
        if (batteryPct != clamped || isWirelessCharging != wirelessCharging || isAnyCharging != anyCharging) {
            batteryPct = clamped
            isWirelessCharging = wirelessCharging
            isAnyCharging = anyCharging
            invalidate()
        }
    }

    fun setNightRedMode(enabled: Boolean) {
        if (nightRedMode != enabled) {
            nightRedMode = enabled
            invalidate()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredH = dp(34f).toInt()
        val desiredW = dp(240f).toInt()
        setMeasuredDimension(
            resolveSize(desiredW, widthMeasureSpec),
            resolveSize(desiredH, heightMeasureSpec)
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val h = height.toFloat()
        if (h <= 4f) return

        val iconH = (h * 0.56f).coerceAtMost(dp(20f))
        val iconW = iconH * 1.95f
        val iconTop = (h - iconH) / 2f
        val iconLeft = dp(2f)

        if (nightRedMode) {
            val redMain = Color.parseColor("#C92820")
            val redDim = Color.parseColor("#8A1C16")
            outlinePaint.color = redDim
            capPaint.color = redDim
            fillPaint.color = redMain
            boltPaint.color = Color.parseColor("#E62E25")
            textPaint.color = redMain
        } else {
            outlinePaint.color = Color.parseColor("#8E95A5")
            capPaint.color = Color.parseColor("#8E95A5")
            fillPaint.color = when {
                isAnyCharging -> Color.parseColor("#30D158")
                batteryPct <= 20 -> Color.parseColor("#FF453A")
                else -> Color.parseColor("#E5E7EB")
            }
            boltPaint.color = Color.parseColor("#30D158")
            textPaint.color = Color.parseColor("#B8C0CF")
        }

        // 1. 绘制电池外框与正极触点
        bodyRect.set(iconLeft, iconTop, iconLeft + iconW, iconTop + iconH)
        val r = dp(4.5f)
        canvas.drawRoundRect(bodyRect, r, r, outlinePaint)

        val capW = dp(2.8f)
        val capH = iconH * 0.42f
        capRect.set(
            bodyRect.right + dp(1.8f),
            bodyRect.centerY() - capH / 2f,
            bodyRect.right + dp(1.8f) + capW,
            bodyRect.centerY() + capH / 2f
        )
        canvas.drawRoundRect(capRect, dp(1.5f), dp(1.5f), capPaint)

        // 2. 绘制内部电量柱
        val innerPad = dp(2.8f)
        val maxFillW = (bodyRect.width() - innerPad * 2f).coerceAtLeast(0f)
        val curFillW = maxFillW * (batteryPct / 100f)
        if (curFillW > 1f) {
            fillRect.set(
                bodyRect.left + innerPad,
                bodyRect.top + innerPad,
                bodyRect.left + innerPad + curFillW,
                bodyRect.bottom - innerPad
            )
            val innerR = dp(2.4f)
            canvas.drawRoundRect(fillRect, innerR, innerR, fillPaint)
        }

        var cursorX = capRect.right + dp(9f)

        // 3. 若处于充电状态，绘制闪电小图标
        if (isAnyCharging) {
            val boltH = iconH * 0.88f
            val boltW = boltH * 0.62f
            val boltTop = (h - boltH) / 2f
            boltPath.reset()
            boltPath.moveTo(cursorX + boltW * 0.58f, boltTop)
            boltPath.lineTo(cursorX, boltTop + boltH * 0.56f)
            boltPath.lineTo(cursorX + boltW * 0.45f, boltTop + boltH * 0.56f)
            boltPath.lineTo(cursorX + boltW * 0.36f, boltTop + boltH)
            boltPath.lineTo(cursorX + boltW, boltTop + boltH * 0.44f)
            boltPath.lineTo(cursorX + boltW * 0.55f, boltTop + boltH * 0.44f)
            boltPath.close()
            canvas.drawPath(boltPath, boltPaint)
            cursorX += boltW + dp(7f)
        }

        // 4. 绘制百分比与充电状态文案
        textPaint.textSize = (h * 0.58f).coerceAtMost(dp(20f))
        val label = when {
            isWirelessCharging -> "$batteryPct% · 无线充电中"
            isAnyCharging -> "$batteryPct% · 充电中"
            else -> "$batteryPct% 电量"
        }
        val baseline = h / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(label, cursorX, baseline, textPaint)
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
}

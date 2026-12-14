package com.wujingfeng.carstandby

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * 第 2 页一体式舞台视图（居中精致尺寸时间 + 底部 MIC 拾音律动波柱 + 轻量级强音穿透时间字体 + 6 套可选波纹配色）：
 * - 普通声音：波柱在时间下方洁净律动，完全不碰触时间字体
 * - 大声节拍/峰值：仅少量最强主频波尖轻盈向上探入时间数字下半~中部笔画内，
 *   通过半透明流光矢量裁剪（clipPath）在白色字体内呈现柔和通透的色彩穿透感，绝不影响一眼看清时间！
 */
class MicSpectrumView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    companion object {
        const val BAR_COUNT = 36
    }

    private val targetLevels = FloatArray(BAR_COUNT)
    private val displayLevels = FloatArray(BAR_COUNT)
    private val peakLevels = FloatArray(BAR_COUNT)
    private val peakHoldUntilMs = LongArray(BAR_COUNT)
    private val peakVelocity = FloatArray(BAR_COUNT)

    private var timeText: String = "12:00"
    private var nightRedMode: Boolean = false
    private var clockAlignLeftForAd: Boolean = false
    private var waveColorTheme: WaveColorTheme = WaveColorTheme.AMBER_GOLD
    private var micPermissionGranted: Boolean = true
    private var isAnimating: Boolean = false
    private var lastFrameMs: Long = 0L

    var onRequestMicPermissionClick: (() -> Unit)? = null
    var onClockBaselineLayout: ((baselineY: Int, digitVisualHeight: Int, viewWidth: Int) -> Unit)? = null

    private val barRect = RectF()
    private val capRect = RectF()
    private val promptRect = RectF()
    private val clockGlyphPath = Path()

    private var cachedGlyphKey: String = ""

    private val clockPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        fontFeatureSettings = "tnum"
        letterSpacing = -0.025f
        textAlign = Paint.Align.LEFT
    }

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val innerGlyphBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val outerShimmerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val peakCapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val innerPeakCapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val baselinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val promptBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val promptStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
    }
    private val promptTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }

    private var cachedWidthForShader: Int = -1
    private var cachedHeightForShader: Int = -1
    private var cachedNightRedForShader: Boolean = false
    private var cachedThemeForShader: WaveColorTheme = WaveColorTheme.AMBER_GOLD

    fun setTimeText(text: String) {
        if (timeText != text) {
            timeText = text
            invalidate()
        }
    }

    fun setClockAlignLeftForAd(alignLeft: Boolean) {
        if (clockAlignLeftForAd != alignLeft) {
            clockAlignLeftForAd = alignLeft
            cachedGlyphKey = ""
            invalidate()
        }
    }

    fun setNightRedMode(enabled: Boolean) {
        if (nightRedMode != enabled) {
            nightRedMode = enabled
            cachedHeightForShader = -1
            invalidate()
        }
    }

    fun setWaveColorTheme(theme: WaveColorTheme) {
        if (waveColorTheme != theme) {
            waveColorTheme = theme
            cachedHeightForShader = -1
            invalidate()
        }
    }

    fun setMicPermissionState(granted: Boolean) {
        if (micPermissionGranted != granted) {
            micPermissionGranted = granted
            if (!granted) {
                targetLevels.fill(0f)
            }
            invalidate()
        }
    }

    fun submitSpectrumBands(bands: FloatArray) {
        val count = minOf(BAR_COUNT, bands.size)
        for (i in 0 until count) {
            targetLevels[i] = bands[i].coerceIn(0f, 1f)
        }
        if (!isAnimating && isAttachedToWindow) {
            startRenderLoop()
        }
    }

    fun startRenderLoop() {
        if (isAnimating) return
        isAnimating = true
        lastFrameMs = SystemClock.elapsedRealtime()
        postInvalidateOnAnimation()
    }

    fun stopRenderLoop() {
        isAnimating = false
        targetLevels.fill(0f)
        displayLevels.fill(0f)
        peakLevels.fill(0f)
        invalidate()
    }

    override fun onDetachedFromWindow() {
        isAnimating = false
        super.onDetachedFromWindow()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!micPermissionGranted && event.action == MotionEvent.ACTION_UP) {
            if (promptRect.contains(event.x, event.y) || event.y >= height * 0.62f) {
                onRequestMicPermissionClick?.invoke()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 10f || h <= 10f) return

        ensureShaders(w.toInt(), h.toInt())

        val nowMs = SystemClock.elapsedRealtime()
        val dtSec = if (lastFrameMs > 0L) {
            ((nowMs - lastFrameMs) / 1000f).coerceIn(0.005f, 0.08f)
        } else {
            0.016f
        }
        lastFrameMs = nowMs

        // 1. 时间排版：有右侧广告卡片时居左半区；关闭广告后恢复居中且字号放大到之前版本的大小
        val clockSizePx = if (clockAlignLeftForAd) {
            min(h * 0.40f, w * 0.175f)
        } else {
            min(h * 0.49f, w * 0.275f)
        }
        clockPaint.textSize = clockSizePx
        clockPaint.color = if (nightRedMode) Color.parseColor("#E62E25") else Color.WHITE

        val textWidth = clockPaint.measureText(timeText)
        val clockStartX = if (clockAlignLeftForAd) {
            ((w * 0.44f) - textWidth).coerceAtLeast(dp(12f)) * 0.5f + dp(14f)
        } else {
            (w - textWidth) * 0.5f
        }
        val clockCenterY = if (clockAlignLeftForAd) h * 0.38f else h * 0.39f
        val fontMetrics = clockPaint.fontMetrics
        val clockBaseline = clockCenterY - (fontMetrics.ascent + fontMetrics.descent) * 0.5f
        val clockBottomEdge = clockBaseline + dp(4f)

        val glyphKey = "$timeText|$clockAlignLeftForAd|${w.toInt()}|${h.toInt()}|${clockSizePx.toInt()}"
        if (glyphKey != cachedGlyphKey) {
            cachedGlyphKey = glyphKey
            clockGlyphPath.reset()
            clockPaint.getTextPath(
                timeText,
                0,
                timeText.length,
                clockStartX,
                clockBaseline,
                clockGlyphPath
            )
            if (clockAlignLeftForAd) {
                val visualDigitH = (-fontMetrics.ascent * 0.74f).toInt().coerceAtLeast(dp(60f).toInt())
                val baselineInt = clockBaseline.toInt()
                post {
                    onClockBaselineLayout?.invoke(baselineInt, visualDigitH, w.toInt())
                }
            }
        }

        // 2. 更新每根波柱的物理包络
        for (i in 0 until BAR_COUNT) {
            val idleBreath = if (!micPermissionGranted) {
                0.04f + 0.025f * sin(nowMs / 430.0 + i * 0.35).toFloat()
            } else {
                0.015f
            }
            val tgt = max(targetLevels[i], idleBreath)
            val cur = displayLevels[i]

            val next = if (tgt >= cur) {
                cur + (tgt - cur) * 0.62f
            } else {
                max(tgt, cur - 1.55f * dtSec)
            }
            displayLevels[i] = next.coerceIn(0f, 1f)

            if (displayLevels[i] >= peakLevels[i]) {
                peakLevels[i] = displayLevels[i]
                peakHoldUntilMs[i] = nowMs + 120L
                peakVelocity[i] = 0f
            } else if (nowMs > peakHoldUntilMs[i]) {
                peakVelocity[i] += 2.6f * dtSec
                peakLevels[i] = max(displayLevels[i], peakLevels[i] - peakVelocity[i] * dtSec)
            }
        }

        // 3. 轻量级穿透高度映射：
        // - 普通声音（0 ~ 0.65）完全留在时间下方的底部区间（距离数字底边留 10dp 呼吸间隙）
        // - 大声波峰（0.65 ~ 1.00）仅让少数突出的波尖轻盈探入时间数字下半至中部（约穿透字体高度的 45%），灵动不遮字！
        val padH = w * 0.065f
        val padBottom = dp(8f)
        val bottomY = h - padBottom
        val belowClockMaxH = (bottomY - clockBottomEdge - dp(10f)).coerceAtLeast(h * 0.23f)
        val lightPenetrateMaxH =
            (bottomY - (clockCenterY - clockSizePx * 0.12f)).coerceAtLeast(belowClockMaxH + dp(28f))

        val usableW = (w - padH * 2f).coerceAtLeast(10f)
        val slotW = usableW / BAR_COUNT.toFloat()
        val barW = (slotW * 0.52f).coerceIn(dp(3.5f), dp(12.5f))
        val corner = barW / 2f
        val minPillH = barW.coerceAtLeast(dp(5f))
        val capH = dp(3.4f).coerceAtMost(barW * 0.65f)

        fun mapLevelToHeight(lvl: Float): Float {
            return if (lvl <= 0.65f) {
                val t = (lvl / 0.65f).coerceIn(0f, 1f)
                minPillH + t * (belowClockMaxH - minPillH)
            } else {
                val surgeT = ((lvl - 0.65f) / 0.35f).coerceIn(0f, 1f).pow(0.92f)
                belowClockMaxH + surgeT * (lightPenetrateMaxH - belowClockMaxH)
            }
        }

        var anyBarPenetratingClock = false

        // === 第一层：底部波柱与悬浮峰值点 ===
        for (i in 0 until BAR_COUNT) {
            val cx = padH + slotW * (i + 0.5f)
            val left = cx - barW / 2f
            val right = cx + barW / 2f

            val lvl = displayLevels[i]
            val barH = mapLevelToHeight(lvl)
            val top = bottomY - barH

            if (top < clockBottomEdge) {
                anyBarPenetratingClock = true
            }

            barRect.set(left, top, right, bottomY)
            if (lvl < 0.035f) {
                canvas.drawRoundRect(barRect, corner, corner, baselinePaint)
            } else {
                canvas.drawRoundRect(barRect, corner, corner, barPaint)
            }

            val peakLvl = peakLevels[i]
            if (peakLvl > 0.08f) {
                val peakTopY = bottomY - mapLevelToHeight(peakLvl)
                if (peakTopY < clockBottomEdge) {
                    anyBarPenetratingClock = true
                }
                val capBottom = (peakTopY - dp(3f)).coerceAtMost(top - dp(2.5f))
                val capTop = (capBottom - capH).coerceAtLeast(dp(1f))
                if (capBottom > capTop + dp(1f) && capBottom < top) {
                    capRect.set(left, capTop, right, capBottom)
                    canvas.drawRoundRect(capRect, capH / 2f, capH / 2f, peakCapPaint)
                }
            }
        }

        // === 第二层：居中时间数字主体 ===
        canvas.drawText(timeText, clockStartX, clockBaseline, clockPaint)

        // === 第三层：轻量半透明字形内穿透流光（仅在大声波峰探入时间底部时触发） ===
        if (anyBarPenetratingClock) {
            for (i in 0 until BAR_COUNT) {
                val lvl = displayLevels[i]
                val barH = mapLevelToHeight(lvl)
                val top = bottomY - barH
                if (top < clockBottomEdge) {
                    val cx = padH + slotW * (i + 0.5f)
                    val left = cx - barW / 2f
                    val right = cx + barW / 2f
                    barRect.set(left, top, right, clockBottomEdge)
                    canvas.drawRoundRect(barRect, corner, corner, outerShimmerPaint)
                }
            }

            val saveCount = canvas.save()
            try {
                canvas.clipPath(clockGlyphPath)
                for (i in 0 until BAR_COUNT) {
                    val cx = padH + slotW * (i + 0.5f)
                    val left = cx - barW / 2f
                    val right = cx + barW / 2f

                    val lvl = displayLevels[i]
                    val barH = mapLevelToHeight(lvl)
                    val top = bottomY - barH
                    if (top < clockBottomEdge) {
                        barRect.set(left, top, right, bottomY)
                        canvas.drawRoundRect(barRect, corner, corner, innerGlyphBarPaint)
                    }

                    val peakLvl = peakLevels[i]
                    if (peakLvl > 0.08f) {
                        val peakTopY = bottomY - mapLevelToHeight(peakLvl)
                        if (peakTopY < clockBottomEdge) {
                            val capBottom = (peakTopY - dp(3f)).coerceAtMost(top - dp(2.5f))
                            val capTop = (capBottom - capH).coerceAtLeast(dp(1f))
                            if (capBottom > capTop + dp(1f) && capBottom < top) {
                                capRect.set(left, capTop, right, capBottom)
                                canvas.drawRoundRect(capRect, capH / 2f, capH / 2f, innerPeakCapPaint)
                            }
                        }
                    }
                }
            } finally {
                canvas.restoreToCount(saveCount)
            }
        }

        if (!micPermissionGranted) {
            promptTextPaint.textSize = dp(13f)
            val msg = "点击授权麦克风 · 开启底部拾音波柱"
            val textW = promptTextPaint.measureText(msg)
            val boxW = (textW + dp(30f)).coerceAtMost(w * 0.86f)
            val boxH = dp(34f)
            val cx = w / 2f
            val cy = bottomY - belowClockMaxH * 0.52f
            promptRect.set(cx - boxW / 2f, cy - boxH / 2f, cx + boxW / 2f, cy + boxH / 2f)
            canvas.drawRoundRect(promptRect, boxH / 2f, boxH / 2f, promptBgPaint)
            canvas.drawRoundRect(promptRect, boxH / 2f, boxH / 2f, promptStrokePaint)
            val baseline = cy - (promptTextPaint.descent() + promptTextPaint.ascent()) / 2f
            canvas.drawText(msg, cx, baseline, promptTextPaint)
        }

        if (isAnimating) {
            postInvalidateOnAnimation()
        }
    }

    private fun ensureShaders(wInt: Int, hInt: Int) {
        if (cachedWidthForShader == wInt &&
            cachedHeightForShader == hInt &&
            cachedNightRedForShader == nightRedMode &&
            cachedThemeForShader == waveColorTheme
        ) {
            return
        }
        cachedWidthForShader = wInt
        cachedHeightForShader = hInt
        cachedNightRedForShader = nightRedMode
        cachedThemeForShader = waveColorTheme

        val wf = wInt.toFloat().coerceAtLeast(1f)
        val hf = hInt.toFloat().coerceAtLeast(1f)

        if (nightRedMode) {
            barPaint.shader = LinearGradient(
                0f, hf, 0f, hf * 0.20f,
                intArrayOf(
                    Color.parseColor("#4D0B08"),
                    Color.parseColor("#B52019"),
                    Color.parseColor("#E62E25")
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            innerGlyphBarPaint.shader = LinearGradient(
                0f, hf * 0.65f, 0f, hf * 0.20f,
                intArrayOf(
                    Color.parseColor("#99400705"),
                    Color.parseColor("#B0FF756B")
                ),
                null,
                Shader.TileMode.CLAMP
            )
            outerShimmerPaint.color = Color.parseColor("#1FE62E25")
            peakCapPaint.color = Color.parseColor("#FF453A")
            innerPeakCapPaint.color = Color.parseColor("#CCFF9E96")
            baselinePaint.color = Color.parseColor("#290706")
            promptBgPaint.color = Color.parseColor("#D9160404")
            promptStrokePaint.color = Color.parseColor("#80E62E25")
            promptTextPaint.color = Color.parseColor("#E62E25")
            return
        }

        // 日间 / 常规模式下应用用户所选的 6 套波纹配色主题（内部穿透层采用 ~65% 半透明柔和玻璃流光）
        baselinePaint.color = Color.parseColor("#222633")
        promptBgPaint.color = Color.parseColor("#D9151822")
        promptStrokePaint.color = Color.parseColor("#66FF9F0A")
        promptTextPaint.color = Color.parseColor("#FF9F0A")

        when (waveColorTheme) {
            WaveColorTheme.AMBER_GOLD -> {
                barPaint.shader = verticalShader(hf, "#FF5E1A", "#FF9F0A", "#FFE082")
                innerGlyphBarPaint.shader = verticalInnerShader(hf, "#A8FF8A00", "#B8FF3B30")
                outerShimmerPaint.color = Color.parseColor("#1FFF9F0A")
                peakCapPaint.color = Color.parseColor("#FF3B30")
                innerPeakCapPaint.color = Color.parseColor("#CCFF3B30")
            }

            WaveColorTheme.OCEAN_CYAN -> {
                barPaint.shader = verticalShader(hf, "#0055FF", "#00C7FC", "#B2F5FF")
                innerGlyphBarPaint.shader = verticalInnerShader(hf, "#A80088FF", "#B800D4FF")
                outerShimmerPaint.color = Color.parseColor("#1F00C7FC")
                peakCapPaint.color = Color.parseColor("#64FFDA")
                innerPeakCapPaint.color = Color.parseColor("#CC00B0FF")
            }

            WaveColorTheme.EMERALD_GREEN -> {
                barPaint.shader = verticalShader(hf, "#0A8A44", "#30D158", "#B9FFAD")
                innerGlyphBarPaint.shader = verticalInnerShader(hf, "#A800A859", "#B830D158")
                outerShimmerPaint.color = Color.parseColor("#1F30D158")
                peakCapPaint.color = Color.parseColor("#FFD60A")
                innerPeakCapPaint.color = Color.parseColor("#CC28CD41")
            }

            WaveColorTheme.NEON_PURPLE -> {
                barPaint.shader = verticalShader(hf, "#6A24F0", "#BF5AF2", "#FF7AF6")
                innerGlyphBarPaint.shader = verticalInnerShader(hf, "#A88E2DE2", "#B8FF2D85")
                outerShimmerPaint.color = Color.parseColor("#1FBF5AF2")
                peakCapPaint.color = Color.parseColor("#FF375F")
                innerPeakCapPaint.color = Color.parseColor("#CCFF375F")
            }

            WaveColorTheme.CORAL_RED -> {
                barPaint.shader = verticalShader(hf, "#9E1422", "#FF3B30", "#FF948A")
                innerGlyphBarPaint.shader = verticalInnerShader(hf, "#A8D70015", "#B8FF453A")
                outerShimmerPaint.color = Color.parseColor("#1FFF3B30")
                peakCapPaint.color = Color.parseColor("#FFD60A")
                innerPeakCapPaint.color = Color.parseColor("#CCFF3B30")
            }

            WaveColorTheme.RAINBOW_SPECTRUM -> {
                val rainbowColors = intArrayOf(
                    Color.parseColor("#FF3B30"),
                    Color.parseColor("#FF9F0A"),
                    Color.parseColor("#30D158"),
                    Color.parseColor("#00C7FC"),
                    Color.parseColor("#BF5AF2")
                )
                barPaint.shader = LinearGradient(
                    wf * 0.06f, 0f, wf * 0.94f, 0f,
                    rainbowColors,
                    null,
                    Shader.TileMode.CLAMP
                )
                val innerRainbow = intArrayOf(
                    Color.parseColor("#B0FF3B30"),
                    Color.parseColor("#B0FF9F0A"),
                    Color.parseColor("#B028CD41"),
                    Color.parseColor("#B000A8FF"),
                    Color.parseColor("#B0BF5AF2")
                )
                innerGlyphBarPaint.shader = LinearGradient(
                    wf * 0.06f, 0f, wf * 0.94f, 0f,
                    innerRainbow,
                    null,
                    Shader.TileMode.CLAMP
                )
                outerShimmerPaint.color = Color.parseColor("#1AFFFFFF")
                peakCapPaint.color = Color.parseColor("#FFE082")
                innerPeakCapPaint.color = Color.parseColor("#CCFF5E3A")
            }
        }
    }

    private fun verticalShader(hf: Float, bottomHex: String, midHex: String, topHex: String) =
        LinearGradient(
            0f, hf, 0f, hf * 0.22f,
            intArrayOf(
                Color.parseColor(bottomHex),
                Color.parseColor(midHex),
                Color.parseColor(topHex)
            ),
            floatArrayOf(0f, 0.56f, 1f),
            Shader.TileMode.CLAMP
        )

    private fun verticalInnerShader(hf: Float, bottomHex: String, topHex: String) =
        LinearGradient(
            0f, hf * 0.65f, 0f, hf * 0.25f,
            intArrayOf(
                Color.parseColor(bottomHex),
                Color.parseColor(topHex)
            ),
            null,
            Shader.TileMode.CLAMP
        )

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
}

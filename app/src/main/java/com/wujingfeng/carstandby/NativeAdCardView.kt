package com.wujingfeng.carstandby

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * 横版原生信息流广告卡片视图（1:1 还原参考图左侧品牌区 + 右侧文案与行动按钮样式）：
 * - 已预留合规「广告」标识与可点击「×」关闭按钮；
 * - 后续接入优量汇 / 穿山甲原生自渲染 SDK 时，只需将广告素材的标题、图片与点击回调绑定到此卡片即可，无需改动布局。
 */
class NativeAdCardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    data class SampleCreative(
        val brandShort: String,
        val brandBgStart: String,
        val brandBgEnd: String,
        val cardBgStart: String,
        val cardBgEnd: String,
        val title: String,
        val subtitle: String,
        val ctaText: String
    )

    private val sampleCreatives = listOf(
        SampleCreative(
            brandShort = "京东\n好物",
            brandBgStart = "#E1251B",
            brandBgEnd = "#B8140C",
            cardBgStart = "#4A1210",
            cardBgEnd = "#1E0909",
            title = "正品行货，急速送达",
            subtitle = "车载无线快充支架专场",
            ctaText = "了解更多  ›"
        ),
        SampleCreative(
            brandShort = "车品\n优选",
            brandBgStart = "#FF7A00",
            brandBgEnd = "#CC4D00",
            cardBgStart = "#3D1E08",
            cardBgEnd = "#170C05",
            title = "智能车载香薰 · 净化空气",
            subtitle = "随车启停  持久清香",
            ctaText = "去看看  ›"
        ),
        SampleCreative(
            brandShort = "数码\n严选",
            brandBgStart = "#1E6BFF",
            brandBgEnd = "#0F45B8",
            cardBgStart = "#102145",
            cardBgEnd = "#0A1020",
            title = "4K 夜视行车记录仪",
            subtitle = "高清广角  停车监控",
            ctaText = "查看详情  ›"
        )
    )

    private var creativeIndex = 0
    var onCloseAdClicked: (() -> Unit)? = null

    private val cardRow: LinearLayout
    private val brandBox: LinearLayout
    private val brandTv: TextView
    private val titleTv: TextView
    private val subtitleTv: TextView
    private val ctaTv: TextView

    init {
        isClickable = true
        isFocusable = true

        cardRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            clipToPadding = false
        }

        // 左侧品牌色块（类似参考图左侧红底品牌徽标区）
        brandBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                32f
            )
            setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
        }

        brandTv = TextView(context).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setTextColor(Color.WHITE)
            setLineSpacing(dp(2f).toFloat(), 1f)
        }
        brandBox.addView(brandTv)

        // 右侧文案与行动按钮区
        val infoCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                68f
            )
            setPadding(dp(16f), dp(12f), dp(22f), dp(12f))
        }

        titleTv = TextView(context).apply {
            maxLines = 2
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
            setLineSpacing(dp(2f).toFloat(), 1f)
        }

        subtitleTv = TextView(context).apply {
            maxLines = 1
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(Color.parseColor("#D9FFFFFF"))
            setPadding(0, dp(3f), 0, dp(9f))
        }

        ctaTv = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#181A20"))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(999f).toFloat()
                setColor(Color.parseColor("#F5F6FA"))
            }
            setPadding(dp(14f), dp(5f), dp(14f), dp(5f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        infoCol.addView(titleTv)
        infoCol.addView(subtitleTv)
        infoCol.addView(ctaTv)

        cardRow.addView(brandBox)
        cardRow.addView(infoCol)
        addView(cardRow)

        // 合规右下角「广告」角标
        val adTagTv = TextView(context).apply {
            text = "广告"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            setTextColor(Color.parseColor("#B3FFFFFF"))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(4f).toFloat()
                setColor(Color.parseColor("#55000000"))
            }
            setPadding(dp(5f), dp(1.5f), dp(5f), dp(1.5f))
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END
            ).apply {
                rightMargin = dp(10f)
                bottomMargin = dp(8f)
            }
        }
        addView(adTagTv)

        // 合规右上角「×」关闭按钮（防止误触，独立可点区域）
        val closeBtn = TextView(context).apply {
            text = "✕"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(Color.parseColor("#CCFFFFFF"))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#55000000"))
            }
            layoutParams = LayoutParams(dp(24f), dp(24f), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(8f)
                rightMargin = dp(8f)
            }
            setOnClickListener {
                onCloseAdClicked?.invoke()
            }
        }
        addView(closeBtn)

        setOnClickListener {
            creativeIndex = (creativeIndex + 1) % sampleCreatives.size
            bindCreative(sampleCreatives[creativeIndex])
            Toast.makeText(
                context,
                "示例广告卡片已切换样式（接入优量汇/穿山甲后点击可打开真实广告）",
                Toast.LENGTH_SHORT
            ).show()
        }

        bindCreative(sampleCreatives[0])
    }

    private fun bindCreative(item: SampleCreative) {
        brandTv.text = item.brandShort
        titleTv.text = item.title
        subtitleTv.text = item.subtitle
        ctaTv.text = item.ctaText

        val radiusPx = dp(20f).toFloat()
        background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(
                Color.parseColor(item.cardBgStart),
                Color.parseColor(item.cardBgEnd)
            )
        ).apply {
            cornerRadius = radiusPx
            setStroke(dp(1f), Color.parseColor("#2BFFFFFF"))
        }

        brandBox.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                Color.parseColor(item.brandBgStart),
                Color.parseColor(item.brandBgEnd)
            )
        ).apply {
            cornerRadii = floatArrayOf(
                radiusPx, radiusPx,
                0f, 0f,
                0f, 0f,
                radiusPx, radiusPx
            )
        }
    }

    private fun dp(value: Float): Int =
        (value * resources.displayMetrics.density).toInt()
}

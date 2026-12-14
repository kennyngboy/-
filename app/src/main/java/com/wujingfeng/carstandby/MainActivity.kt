package com.wujingfeng.carstandby

import android.Manifest
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch

/**
 * 全品牌通用设置主页（v2.0.0 稳定版）：
 * - 不涉及锁屏强行唤醒，不依赖任何特定品牌私有接口，所有安卓手机通用
 * - 非锁屏状态下：无线充电 + 手机横屏 -> 自动像 iPhone StandBy 一样全屏显示时间与日历
 * - 手机转成竖屏 或 拿离无线充电器 -> 自动平滑退出退回原本桌面/界面
 */
class MainActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_AUTO_REQUEST_MIC = "extra_auto_request_mic"
    }

    private lateinit var tvLiveStatusBadge: TextView
    private lateinit var tvLiveStatusDetail: TextView
    private lateinit var switchMasterService: MaterialSwitch
    private lateinit var switchNightRed: MaterialSwitch
    private lateinit var switchAdPreview: MaterialSwitch
    private lateinit var switchWiredTest: MaterialSwitch
    private lateinit var tvPermSummaryBadge: TextView
    private lateinit var btnWaveColorOption: MaterialButton

    private var activePermSheetRefresh: (() -> Unit)? = null

    private val requestMicPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                Toast.makeText(this, "麦克风拾音律动已就绪！滑到第 2 页即可体验声波跳动", Toast.LENGTH_SHORT).show()
                StandbyMonitorService.startOrRefresh(this)
            } else {
                UniversalPermissionHelper.openAppDetails(this, "请在权限设置中允许麦克风，以开启第 2 页底部拾音波柱")
            }
            refreshUiStates()
            activePermSheetRefresh?.invoke()
        }

    private val busStatusListener: () -> Unit = {
        if (!isFinishing && !isDestroyed) {
            updateLiveTelemetryCard()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildHomeLayout())

        if (!AppPrefs.isPrivacyAccepted(this)) {
            PrivacyPolicyHelper.showFirstLaunchConsentDialog(
                context = this,
                onAgreed = {
                    if (AppPrefs.isServiceEnabled(this)) {
                        StandbyMonitorService.startOrRefresh(this)
                    }
                    refreshUiStates()
                    handleIncomingMicRequest(intent)
                },
                onDeclined = {
                    finishAffinity()
                }
            )
            return
        }

        if (AppPrefs.isServiceEnabled(this)) {
            StandbyMonitorService.startOrRefresh(this)
        }
        handleIncomingMicRequest(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingMicRequest(intent)
    }

    private fun handleIncomingMicRequest(incoming: Intent?) {
        if (incoming?.getBooleanExtra(EXTRA_AUTO_REQUEST_MIC, false) == true) {
            incoming.removeExtra(EXTRA_AUTO_REQUEST_MIC)
            if (!UniversalPermissionHelper.isMicPermissionGranted(this)) {
                requestMicPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        AppStateBus.addStatusListener(busStatusListener)
    }

    override fun onResume() {
        super.onResume()
        if (AppPrefs.isPrivacyAccepted(this) &&
            AppPrefs.isServiceEnabled(this) &&
            !AppStateBus.isServiceRunning
        ) {
            StandbyMonitorService.startOrRefresh(this)
        }
        refreshUiStates()
        activePermSheetRefresh?.invoke()
    }

    override fun onStop() {
        AppStateBus.removeStatusListener(busStatusListener)
        super.onStop()
    }

    private fun buildHomeLayout(): View {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0B0D12"))
            isFillViewport = true
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f), dp(26f), dp(20f), dp(36f))
        }

        // 1. 顶部标题栏
        val titleTv = TextView(this).apply {
            text = "无线充电时钟效果"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#F5F7FA"))
        }
        val subtitleTv = TextView(this).apply {
            text = "全品牌通用版 · 非锁屏横屏无线充自动显示，转竖屏或断电自动退出"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(Color.parseColor("#929CB0"))
            setPadding(0, dp(4f), 0, dp(18f))
        }
        root.addView(titleTv)
        root.addView(subtitleTv)

        // 2. Hero 状态与「立即预览」主卡片
        val heroCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedCardDrawable("#141720", "#282E3D", 22f)
            setPadding(dp(20f), dp(18f), dp(20f), dp(18f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(16f)
            }
        }

        val miniMock = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedCardDrawable("#000000", "#242936", 16f)
            setPadding(dp(18f), dp(14f), dp(18f), dp(14f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(14f)
            }
        }

        val mockLeft = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        mockLeft.addView(TextView(this).apply {
            text = ClockFormatter.formatTime(this@MainActivity)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 36f)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            fontFeatureSettings = "tnum"
            setTextColor(Color.WHITE)
            includeFontPadding = false
        })
        mockLeft.addView(TextView(this).apply {
            text = ClockFormatter.formatDateWeek()
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#FF9F0A"))
        })

        val mockRightBadge = TextView(this).apply {
            text = "双页极简滑屏\n波纹穿字律动"
            gravity = Gravity.END
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.parseColor("#8A93A6"))
            setLineSpacing(dp(2f).toFloat(), 1f)
        }
        miniMock.addView(mockLeft)
        miniMock.addView(mockRightBadge)

        tvLiveStatusBadge = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#30D158"))
        }

        tvLiveStatusDetail = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(Color.parseColor("#929CB0"))
            setPadding(0, dp(4f), 0, dp(14f))
        }

        val btnPreviewNow = MaterialButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            text = "立即预览待机界面"
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#0B0D12"))
            backgroundTintList =
                android.content.res.ColorStateList.valueOf(Color.parseColor("#FF9F0A"))
            cornerRadius = dp(14f)
            insetTop = 0
            insetBottom = 0
            minimumHeight = dp(50f)
            setOnClickListener {
                try {
                    val previewIntent = Intent(this@MainActivity, StandbyActivity::class.java).apply {
                        putExtra(StandbyActivity.EXTRA_IS_PREVIEW, true)
                    }
                    startActivity(previewIntent)
                } catch (_: Throwable) {
                }
            }
        }

        heroCard.addView(miniMock)
        heroCard.addView(tvLiveStatusBadge)
        heroCard.addView(tvLiveStatusDetail)
        heroCard.addView(btnPreviewNow)
        root.addView(heroCard)

        // 3. 通用基础权限引导卡片
        val permCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedCardDrawable("#161922", "#2A3040", 20f)
            setPadding(dp(18f), dp(16f), dp(18f), dp(16f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(16f)
            }
        }

        val permTopRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val permTitle = TextView(this).apply {
            text = "后台自动弹出权限"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#F5F7FA"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        tvPermSummaryBadge = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
        }
        permTopRow.addView(permTitle)
        permTopRow.addView(tvPermSummaryBadge)

        val permDesc = TextView(this).apply {
            text = "开启「上层显示（悬浮窗）」「允许后台运行」与「麦克风拾音（用于第 2 页底部跳动波柱）」，退回桌面后横屏无线充即可自动弹出。"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.parseColor("#929CB0"))
            setLineSpacing(dp(2f).toFloat(), 1f)
            setPadding(0, dp(8f), 0, dp(14f))
        }

        val btnPermissionGuide = MaterialButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            text = "权限引导（悬浮窗 · 后台 · 麦克风拾音）"
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#FF9F0A"))
            backgroundTintList =
                android.content.res.ColorStateList.valueOf(Color.parseColor("#24FF9F0A"))
            strokeColor =
                android.content.res.ColorStateList.valueOf(Color.parseColor("#55FF9F0A"))
            strokeWidth = dp(1f)
            cornerRadius = dp(12f)
            insetTop = 0
            insetBottom = 0
            minimumHeight = dp(46f)
            setOnClickListener {
                showUniversalPermissionSheet()
            }
        }

        permCard.addView(permTopRow)
        permCard.addView(permDesc)
        permCard.addView(btnPermissionGuide)
        root.addView(permCard)

        // 4. 功能设置开关卡片
        val settingsCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedCardDrawable("#161922", "#262B38", 20f)
            setPadding(dp(18f), dp(8f), dp(18f), dp(8f))
        }

        switchMasterService = MaterialSwitch(this).apply {
            isChecked = AppPrefs.isServiceEnabled(this@MainActivity)
            setOnCheckedChangeListener { _, checked ->
                AppPrefs.setServiceEnabled(this@MainActivity, checked)
                if (checked) {
                    StandbyMonitorService.startOrRefresh(this@MainActivity)
                } else {
                    StandbyMonitorService.stopService(this@MainActivity)
                }
                updateLiveTelemetryCard()
            }
        }
        settingsCard.addView(
            buildSwitchRow(
                title = "后台服务总开关",
                subtitle = "非锁屏状态下，横屏无线充电自动弹出常亮；转成竖屏或拔电自动退出",
                switchView = switchMasterService
            )
        )
        settingsCard.addView(buildDivider())

        switchNightRed = MaterialSwitch(this).apply {
            isChecked = AppPrefs.isNightRedEnabled(this@MainActivity)
            setOnCheckedChangeListener { _, checked ->
                AppPrefs.setNightRedEnabled(this@MainActivity, checked)
            }
        }
        settingsCard.addView(
            buildSwitchRow(
                title = "夜间暗红光模式",
                subtitle = "结合光线传感器自动调节屏幕亮度，夜间昏暗车内自动切换为不刺眼的暗红色",
                switchView = switchNightRed
            )
        )
        settingsCard.addView(buildDivider())

        // 拾音波纹颜色选择按钮行
        val waveColorRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(14f), 0, dp(14f))
        }
        val waveColorTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(0, 0, dp(12f), 0)
        }
        waveColorTextCol.addView(TextView(this).apply {
            text = "拾音波纹颜色"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#F5F7FA"))
        })
        waveColorTextCol.addView(TextView(this).apply {
            text = "选择第 2 页底部跳动波柱与穿透字体的色彩风格（待机页轻触屏幕也可快捷换色）"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.6f)
            setTextColor(Color.parseColor("#8E97AA"))
            setPadding(0, dp(3f), 0, 0)
        })

        btnWaveColorOption = MaterialButton(this).apply {
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            cornerRadius = dp(10f)
            insetTop = 0
            insetBottom = 0
            minimumHeight = dp(38f)
            setPadding(dp(12f), 0, dp(12f), 0)
            setOnClickListener {
                showWaveColorPickerDialog()
            }
        }
        waveColorRow.addView(waveColorTextCol)
        waveColorRow.addView(btnWaveColorOption)
        settingsCard.addView(waveColorRow)
        settingsCard.addView(buildDivider())

        // 信息流广告卡片预览开关（复刻参考图样式，方便自己体验效果）
        switchAdPreview = MaterialSwitch(this).apply {
            isChecked = AppPrefs.isAdPreviewEnabled(this@MainActivity)
            setOnCheckedChangeListener { _, checked ->
                AppPrefs.setAdPreviewEnabled(this@MainActivity, checked)
            }
        }
        settingsCard.addView(
            buildSwitchRow(
                title = "信息流广告卡片体验",
                subtitle = "在第 2 页时间右侧展示横版圆角广告卡片（带合规「广告」标识与关闭按钮，夜间红光自动隐藏）",
                switchView = switchAdPreview
            )
        )
        settingsCard.addView(buildDivider())

        switchWiredTest = MaterialSwitch(this).apply {
            isChecked = AppPrefs.isWiredTestAllowed(this@MainActivity)
            setOnCheckedChangeListener { _, checked ->
                AppPrefs.setWiredTestAllowed(this@MainActivity, checked)
                if (AppPrefs.isServiceEnabled(this@MainActivity)) {
                    StandbyMonitorService.startOrRefresh(this@MainActivity)
                }
            }
        }
        settingsCard.addView(
            buildSwitchRow(
                title = "兼容有线充电触发（测试可选）",
                subtitle = "默认关闭（仅无线充电触发）；开启后插普通数据线横屏也能体验自动弹出与竖屏退出",
                switchView = switchWiredTest
            )
        )

        root.addView(settingsCard)

        val footerTip = TextView(this).apply {
            text = "双页左右滑屏说明：\n• 第 1 页：左侧大号时间日期电量 + 右侧当月红圈日历卡片。\n• 第 2 页：顶部日期星期与电量 + 正中适中大小时间 + 底部 MIC 实时拾音波柱（大声波峰会轻盈穿透时间字体内部）。"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(Color.parseColor("#6D768A"))
            setLineSpacing(dp(3f).toFloat(), 1f)
            setPadding(dp(4f), dp(18f), dp(4f), 0)
        }
        root.addView(footerTip)

        val privacyLinkBtn = TextView(this).apply {
            text = "查看《用户协议与隐私政策》（开发者：吴境峰） ›"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.parseColor("#FF9F0A"))
            setPadding(dp(4f), dp(12f), dp(4f), dp(8f))
            setOnClickListener {
                PrivacyPolicyHelper.showReadOnlyDialog(this@MainActivity)
            }
        }
        root.addView(privacyLinkBtn)

        scroll.addView(root)
        return scroll
    }

    private fun refreshUiStates() {
        val serviceOn = AppPrefs.isServiceEnabled(this)
        if (switchMasterService.isChecked != serviceOn) {
            switchMasterService.isChecked = serviceOn
        }
        if (switchNightRed.isChecked != AppPrefs.isNightRedEnabled(this)) {
            switchNightRed.isChecked = AppPrefs.isNightRedEnabled(this)
        }
        if (switchAdPreview.isChecked != AppPrefs.isAdPreviewEnabled(this)) {
            switchAdPreview.isChecked = AppPrefs.isAdPreviewEnabled(this)
        }
        if (switchWiredTest.isChecked != AppPrefs.isWiredTestAllowed(this)) {
            switchWiredTest.isChecked = AppPrefs.isWiredTestAllowed(this)
        }

        refreshWaveColorButtonStyle()

        val overlayOk = UniversalPermissionHelper.isOverlayGranted(this)
        val micOk = UniversalPermissionHelper.isMicPermissionGranted(this)
        if (overlayOk && micOk) {
            tvPermSummaryBadge.text = "✓ 后台与拾音已就绪"
            tvPermSummaryBadge.setTextColor(Color.parseColor("#30D158"))
            tvPermSummaryBadge.background = roundedCardDrawable("#1F30D158", "#4D30D158", 99f)
        } else if (overlayOk) {
            tvPermSummaryBadge.text = "✓ 后台就绪 · 待开拾音"
            tvPermSummaryBadge.setTextColor(Color.parseColor("#FF9F0A"))
            tvPermSummaryBadge.background = roundedCardDrawable("#26FF9F0A", "#55FF9F0A", 99f)
        } else {
            tvPermSummaryBadge.text = "⚠️ 必开悬浮窗才能后台弹出"
            tvPermSummaryBadge.setTextColor(Color.parseColor("#FF9F0A"))
            tvPermSummaryBadge.background = roundedCardDrawable("#26FF9F0A", "#55FF9F0A", 99f)
        }

        updateLiveTelemetryCard()
    }

    private fun updateLiveTelemetryCard() {
        val enabled = AppPrefs.isServiceEnabled(this)
        if (!enabled) {
            tvLiveStatusBadge.text = "● 后台监听服务已关闭"
            tvLiveStatusBadge.setTextColor(Color.parseColor("#8E95A5"))
            tvLiveStatusDetail.text = "开启下方「后台服务总开关」后，非锁屏横屏无线充电即可自动显示。"
            return
        }

        tvLiveStatusBadge.text = "● 后台守护服务运行中"
        tvLiveStatusBadge.setTextColor(Color.parseColor("#30D158"))

        val chargePart = if (AppStateBus.isChargingMatched) {
            "充电已连接"
        } else {
            "等待无线充电"
        }
        val posePart = when (AppStateBus.currentPose) {
            PhysicalOrientationTracker.Pose.LANDSCAPE -> "横屏状态"
            PhysicalOrientationTracker.Pose.PORTRAIT -> "竖屏状态"
            else -> "横屏自动显示 · 竖屏自动退出"
        }
        tvLiveStatusDetail.text = "实时状态：$chargePart  ·  $posePart"
    }

    private fun showUniversalPermissionSheet() {
        val dialog = BottomSheetDialog(this)
        val sheetRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedCardDrawable("#161922", "#2A3040", 24f)
            setPadding(dp(20f), dp(22f), dp(20f), dp(28f))
        }

        val sheetTitle = TextView(this).apply {
            text = "通用权限设置引导"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#F5F7FA"))
        }
        val sheetSub = TextView(this).apply {
            text = "适用于所有品牌安卓手机，只需开启以下 2 项标准设置即可稳定后台弹出："
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.parseColor("#929CB0"))
            setPadding(0, dp(6f), 0, dp(16f))
        }
        sheetRoot.addView(sheetTitle)
        sheetRoot.addView(sheetSub)

        val btnOverlay = MaterialButton(this)
        sheetRoot.addView(
            buildPermGuideItem(
                stepTitle = "1. 显示在其他应用上层（悬浮窗）",
                stepDesc = "必开：允许应用在桌面后台检测到横屏无线充电时自动弹出待机画面",
                actionBtn = btnOverlay
            ) {
                UniversalPermissionHelper.openOverlaySettings(this)
            }
        )

        val btnBattery = MaterialButton(this)
        sheetRoot.addView(
            buildPermGuideItem(
                stepTitle = "2. 允许后台运行（电池管理）",
                stepDesc = "进入应用详情 → 电池/耗电管理，设为「无限制 / 允许后台运行」，避免后台被省电休眠",
                actionBtn = btnBattery
            ) {
                UniversalPermissionHelper.openBackgroundBatterySettings(this)
            }
        )

        val btnMic = MaterialButton(this)
        sheetRoot.addView(
            buildPermGuideItem(
                stepTitle = "3. 麦克风拾音权限（第 2 页底部波柱）",
                stepDesc = "仅在滑到第 2 页时实时采集车内声音驱动频谱波柱跳动，纯本地内存分析不录音不联网",
                actionBtn = btnMic
            ) {
                if (!UniversalPermissionHelper.isMicPermissionGranted(this)) {
                    requestMicPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                } else {
                    Toast.makeText(this, "麦克风拾音权限已开启", Toast.LENGTH_SHORT).show()
                }
            }
        )

        val refreshSheet = {
            stylePermButton(
                btnOverlay,
                granted = UniversalPermissionHelper.isOverlayGranted(this),
                grantedLabel = "已开启",
                pendingLabel = "去开启"
            )
            stylePermButton(
                btnBattery,
                granted = UniversalPermissionHelper.isIgnoringBatteryOptimizations(this),
                grantedLabel = "已无限制",
                pendingLabel = "去设置"
            )
            stylePermButton(
                btnMic,
                granted = UniversalPermissionHelper.isMicPermissionGranted(this),
                grantedLabel = "已授权",
                pendingLabel = "一键授权"
            )
        }

        refreshSheet()
        activePermSheetRefresh = refreshSheet
        dialog.setOnDismissListener {
            activePermSheetRefresh = null
            refreshUiStates()
        }

        dialog.setContentView(sheetRoot)
        dialog.show()
    }

    private fun refreshWaveColorButtonStyle() {
        val theme = AppPrefs.getWaveColorTheme(this)
        val shortLabel = theme.displayName.substringBefore("（")
        btnWaveColorOption.text = "● $shortLabel"
        val color = Color.parseColor(theme.previewColorHex)
        btnWaveColorOption.setTextColor(color)
        btnWaveColorOption.backgroundTintList =
            android.content.res.ColorStateList.valueOf(Color.parseColor("#242938"))
        btnWaveColorOption.strokeColor =
            android.content.res.ColorStateList.valueOf(color)
        btnWaveColorOption.strokeWidth = dp(1f)
    }

    private fun showWaveColorPickerDialog() {
        val allThemes = WaveColorTheme.entries
        val names = allThemes.map { it.displayName }.toTypedArray()
        val currentIdx = allThemes.indexOf(AppPrefs.getWaveColorTheme(this)).coerceAtLeast(0)

        AlertDialog.Builder(this)
            .setTitle("选择拾音波纹颜色风格")
            .setSingleChoiceItems(names, currentIdx) { dialog, which ->
                val chosen = allThemes[which]
                AppPrefs.setWaveColorTheme(this, chosen)
                refreshWaveColorButtonStyle()
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun buildPermGuideItem(
        stepTitle: String,
        stepDesc: String,
        actionBtn: MaterialButton,
        onClick: () -> Unit
    ): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedCardDrawable("#10131A", "#232836", 16f)
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10f)
            }
        }

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(0, 0, dp(10f), 0)
        }
        textCol.addView(TextView(this).apply {
            text = stepTitle
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#F5F7FA"))
        })
        textCol.addView(TextView(this).apply {
            text = stepDesc
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.parseColor("#8D97AA"))
            setPadding(0, dp(3f), 0, 0)
        })

        actionBtn.apply {
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            cornerRadius = dp(10f)
            insetTop = 0
            insetBottom = 0
            minimumWidth = dp(86f)
            minimumHeight = dp(38f)
            setPadding(dp(12f), 0, dp(12f), 0)
            setOnClickListener { onClick() }
        }

        box.addView(textCol)
        box.addView(actionBtn)
        return box
    }

    private fun stylePermButton(
        button: MaterialButton,
        granted: Boolean,
        grantedLabel: String,
        pendingLabel: String
    ) {
        if (granted) {
            button.text = "✓ $grantedLabel"
            button.setTextColor(Color.parseColor("#30D158"))
            button.backgroundTintList =
                android.content.res.ColorStateList.valueOf(Color.parseColor("#1F30D158"))
        } else {
            button.text = pendingLabel
            button.setTextColor(Color.parseColor("#FF9F0A"))
            button.backgroundTintList =
                android.content.res.ColorStateList.valueOf(Color.parseColor("#26FF9F0A"))
        }
    }

    private fun buildSwitchRow(
        title: String,
        subtitle: String,
        switchView: MaterialSwitch
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(14f), 0, dp(14f))
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(0, 0, dp(12f), 0)
        }
        col.addView(TextView(this).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#F5F7FA"))
        })
        col.addView(TextView(this).apply {
            text = subtitle
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f)
            setTextColor(Color.parseColor("#8E97AA"))
            setPadding(0, dp(3f), 0, 0)
        })
        row.addView(col)
        row.addView(switchView)
        return row
    }

    private fun buildDivider(): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(1f)
        )
        setBackgroundColor(Color.parseColor("#222734"))
    }

    private fun roundedCardDrawable(
        fillHex: String,
        strokeHex: String,
        radiusDp: Float
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(radiusDp).toFloat()
        setColor(Color.parseColor(fillHex))
        setStroke(dp(1f), Color.parseColor(strokeHex))
    }

    private fun dp(value: Float): Int =
        (value * resources.displayMetrics.density).toInt()
}

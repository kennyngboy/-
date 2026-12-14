package com.wujingfeng.carstandby

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.TypedValue
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog

/**
 * 合规《用户协议与隐私政策》组件：
 * - 声明主体：吴境峰（个人开发者），联系邮箱：13351677@qq.com
 * - 首次启动未同意前不启动后台服务、不注册或读取任何系统敏感权限
 * - 支持在主页随时点击查看完整隐私政策文本
 */
object PrivacyPolicyHelper {

    const val FULL_POLICY_TEXT = """《无线充电时钟效果》用户协议与隐私政策

更新日期：2026年12月9日
生效日期：2026年12月9日
应用名称：无线充电时钟效果
开发及运营者（声明主体）：吴境峰
联系邮箱：13351677@qq.com

欢迎您使用「无线充电时钟效果」（以下简称“本应用”）。本应用是由个人开发者吴境峰独立开发并运营的纯本地离线无线充电横屏待机时钟工具。在您使用本应用前，请仔细阅读并充分理解本协议与隐私政策的全部内容。

一、我们如何收集与使用您的信息（权限最小化原则）
1. 纯离线运行，不收集个人身份信息：
本应用未申请任何网络访问权限（无 INTERNET 权限），未接入任何第三方统计、推送、广告或商业化 SDK，不会向任何服务器上传或共享您的任何数据。本应用亦不会收集您的姓名、手机号、位置信息、通讯录、设备 IMEI/OAID/MAC 等唯一设备标识符。

2. 必要系统权限的说明与用途：
为实现核心功能，本应用仅在必要场景下使用以下权限，您可随时在系统设置中撤回授权：
（1）显示在其他应用上层（悬浮窗权限 / SYSTEM_ALERT_WINDOW）：用于在手机处于非锁屏状态且横屏接触无线充电器时，在桌面或应用上方自动弹出全屏时钟与日历待机界面。
（2）麦克风权限（RECORD_AUDIO，仅第2页可选）：仅在您主动授权并将待机画面切换至第 2 页「拾音波柱」视图时，在手机本地内存中实时计算环境声音频谱并驱动波柱跳动动画。画面切回第 1 页或退出待机后，本应用将立即关闭并释放麦克风。本应用绝不录制、保存、存储或上传任何音频文件。
（3）传感器使用（光线传感器、重力加速度传感器）：仅用于本地判断手机横竖屏放置姿态及随环境光自动调节屏幕显示亮度与夜间暗红光护眼模式，无需您额外授权，亦不记录或上传任何传感器数据。
（4）电池充电状态读取：仅在本地读取无线充电接入与电量百分比状态，用于控制待机界面的自动进入与退出及电量显示。

二、信息的存储、分享与第三方服务
本应用的所有配置偏好（如后台开关状态、夜间红光开关、波纹配色选择）仅保存在您本机应用私有沙盒目录中。卸载本应用后，所有本地配置数据将被系统自动清除。本应用不会向任何第三方分享、转让或披露任何信息。

三、账号注册、注销及数据管理说明
本应用为纯本地工具软件，无需注册或登录任何账号即可使用全部功能，因此不涉及账号注销流程。如您希望清除本应用在本机保存的界面偏好设置，可在手机系统「设置 -> 应用管理 -> 无线充电时钟效果 -> 清除数据」中一键清理。如您对个人隐私或权限使用有任何疑问、投诉或建议，请通过邮箱 13351677@qq.com 联系开发者吴境峰，我们将在 15 个工作日内予以回复处理。

四、个性化推荐说明
本应用不联网、不建立用户画像，不存在任何个性化推荐或定向推送服务。

五、未成年人及儿童隐私保护
本应用不主动收集任何用户的个人信息（包括未满 14 周岁儿童的个人信息）。若监护人发现任何与本应用相关的未成年人隐私疑问，请通过邮箱 13351677@qq.com 与我们联系。

六、用户协议与免责提示
1. 行车安全提示：本应用仅供在车辆安全固定手机支架后作为直观的时钟与日历辅助展示使用。请驾驶员严格遵守交通法规，切勿在车辆行驶过程中手持手机或分心操作屏幕设置，由此引发的一切交通安全责任由使用者自行承担。
2. 隐私政策独立一致性声明：本应用内展示的隐私政策与各大应用商店备案展示的隐私政策内容及声明主体（吴境峰）完全一致。

点击“同意并继续”即表示您已充分阅读并同意上述《用户协议与隐私政策》。"""

    fun showFirstLaunchConsentDialog(
        context: Context,
        onAgreed: () -> Unit,
        onDeclined: () -> Unit
    ) {
        val density = context.resources.displayMetrics.density
        fun dp(v: Float) = (v * density).toInt()

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f), dp(10f), dp(20f), dp(6f))
        }

        val summaryView = TextView(context).apply {
            text = "感谢使用「无线充电时钟效果」（开发者：吴境峰）。\n本应用为纯本地离线工具，无网络权限，绝不上传任何个人数据。使用过程中仅在必要时申请「悬浮窗」与「麦克风（第2页本地拾音波柱）」权限。"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.parseColor("#FF9F0A"))
            setLineSpacing(dp(2f).toFloat(), 1f)
            setPadding(0, 0, 0, dp(10f))
        }

        val scrollView = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(260f)
            )
            setBackgroundColor(Color.parseColor("#11141C"))
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
        }

        val policyTv = TextView(context).apply {
            text = FULL_POLICY_TEXT
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            setTextColor(Color.parseColor("#D5DCE8"))
            setLineSpacing(dp(3f).toFloat(), 1f)
        }
        scrollView.addView(policyTv)

        container.addView(summaryView)
        container.addView(scrollView)

        val dialog = AlertDialog.Builder(context)
            .setTitle("用户协议与隐私政策")
            .setView(container)
            .setCancelable(false)
            .setPositiveButton("同意并继续") { d, _ ->
                AppPrefs.setPrivacyAccepted(context, true)
                d.dismiss()
                onAgreed()
            }
            .setNegativeButton("不同意并退出") { d, _ ->
                d.dismiss()
                onDeclined()
            }
            .create()

        dialog.setCanceledOnTouchOutside(false)
        dialog.show()

        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.apply {
            setTextColor(Color.parseColor("#FF9F0A"))
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.apply {
            setTextColor(Color.parseColor("#8E97AA"))
        }
    }

    fun showReadOnlyDialog(context: Context) {
        val density = context.resources.displayMetrics.density
        fun dp(v: Float) = (v * density).toInt()

        val scrollView = ScrollView(context).apply {
            setPadding(dp(20f), dp(12f), dp(20f), dp(8f))
        }
        val tv = TextView(context).apply {
            text = FULL_POLICY_TEXT
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(Color.parseColor("#D5DCE8"))
            setLineSpacing(dp(3f).toFloat(), 1f)
        }
        scrollView.addView(tv)

        AlertDialog.Builder(context)
            .setTitle("用户协议与隐私政策")
            .setView(scrollView)
            .setPositiveButton("我知道了", null)
            .show()
    }
}

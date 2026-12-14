package com.wujingfeng.carstandby

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.ContextCompat

/**
 * 全品牌安卓通用权限检测与标准系统设置跳转助手：
 * 100% 采用 Android 官方公开 Settings Action，兼容所有品牌与系统版本，零私有类名、零崩溃风险。
 */
object UniversalPermissionHelper {

    fun isOverlayGranted(context: Context): Boolean {
        return try {
            Settings.canDrawOverlays(context)
        } catch (_: Throwable) {
            false
        }
    }

    fun isMicPermissionGranted(context: Context): Boolean {
        return try {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        return try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isIgnoringBatteryOptimizations(context.packageName) ?: false
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * 打开标准安卓「显示在其他应用上层 / 悬浮窗」设置页（用于在桌面非锁屏状态下自动弹出待机画面）
     */
    fun openOverlaySettings(context: Context) {
        val packageUri = Uri.fromParts("package", context.packageName, null)
        val perAppOverlay = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri)
        if (tryStart(context, perAppOverlay)) {
            Toast.makeText(context, "请开启「无线充电时钟效果」的上层显示（悬浮窗）权限", Toast.LENGTH_LONG).show()
            return
        }

        val generalOverlay = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
        if (tryStart(context, generalOverlay)) {
            Toast.makeText(context, "请在列表中找到「无线充电时钟效果」并开启权限", Toast.LENGTH_LONG).show()
            return
        }

        openAppDetails(context, "请在权限设置中开启悬浮窗 / 上层显示权限")
    }

    /**
     * 打开标准安卓应用详情 / 电池优化设置页（用于允许后台运行）
     */
    fun openBackgroundBatterySettings(context: Context) {
        openAppDetails(
            context,
            "请在「电池 / 耗电管理」中设为无限制（允许后台运行）"
        )
    }

    fun openAppDetails(context: Context, tip: String? = null) {
        val packageUri = Uri.fromParts("package", context.packageName, null)
        val detailIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)
        if (!tryStart(context, detailIntent)) {
            tryStart(context, Intent(Settings.ACTION_SETTINGS))
        }
        if (!tip.isNullOrBlank()) {
            Toast.makeText(context, tip, Toast.LENGTH_LONG).show()
        }
    }

    private fun tryStart(context: Context, intent: Intent): Boolean {
        return try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }
}

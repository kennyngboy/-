package com.wujingfeng.carstandby

import android.content.Context
import android.content.Intent
import android.os.BatteryManager

enum class WaveColorTheme(
    val id: Int,
    val displayName: String,
    val previewColorHex: String
) {
    AMBER_GOLD(0, "流光暖橙（默认）", "#FF9F0A"),
    OCEAN_CYAN(1, "冰川青蓝", "#00C7FC"),
    EMERALD_GREEN(2, "极光翠绿", "#30D158"),
    NEON_PURPLE(3, "赛博紫粉", "#BF5AF2"),
    CORAL_RED(4, "烈焰珊瑚红", "#FF453A"),
    RAINBOW_SPECTRUM(5, "炫彩全频彩虹", "#FFD60A");

    companion object {
        fun fromId(id: Int): WaveColorTheme =
            entries.firstOrNull { it.id == id } ?: AMBER_GOLD

        fun next(current: WaveColorTheme): WaveColorTheme {
            val idx = entries.indexOf(current)
            return entries[(idx + 1) % entries.size]
        }
    }
}

object AppPrefs {
    private const val PREFS_NAME = "oppo_car_standby_prefs"
    private const val KEY_SERVICE_ENABLED = "service_enabled"
    private const val KEY_NIGHT_RED_ENABLED = "night_red_enabled"
    private const val KEY_ALLOW_WIRED_TEST = "allow_wired_test"
    private const val KEY_LAST_PAGE_INDEX = "last_page_index"
    private const val KEY_WAVE_COLOR_THEME_ID = "wave_color_theme_id"
    private const val KEY_PRIVACY_ACCEPTED = "privacy_accepted_v1"
    private const val KEY_AD_PREVIEW_ENABLED = "ad_preview_enabled"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isServiceEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SERVICE_ENABLED, true)

    fun setServiceEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_SERVICE_ENABLED, enabled).apply()
    }

    fun isNightRedEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_NIGHT_RED_ENABLED, true)

    fun setNightRedEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_NIGHT_RED_ENABLED, enabled).apply()
    }

    fun isWiredTestAllowed(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ALLOW_WIRED_TEST, false)

    fun setWiredTestAllowed(context: Context, allowed: Boolean) {
        prefs(context).edit().putBoolean(KEY_ALLOW_WIRED_TEST, allowed).apply()
    }

    fun getLastPageIndex(context: Context): Int =
        prefs(context).getInt(KEY_LAST_PAGE_INDEX, 0).coerceIn(0, 1)

    fun setLastPageIndex(context: Context, index: Int) {
        prefs(context).edit().putInt(KEY_LAST_PAGE_INDEX, index.coerceIn(0, 1)).apply()
    }

    fun getWaveColorTheme(context: Context): WaveColorTheme =
        WaveColorTheme.fromId(prefs(context).getInt(KEY_WAVE_COLOR_THEME_ID, 0))

    fun setWaveColorTheme(context: Context, theme: WaveColorTheme) {
        prefs(context).edit().putInt(KEY_WAVE_COLOR_THEME_ID, theme.id).apply()
    }

    fun isPrivacyAccepted(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PRIVACY_ACCEPTED, false)

    fun setPrivacyAccepted(context: Context, accepted: Boolean) {
        prefs(context).edit().putBoolean(KEY_PRIVACY_ACCEPTED, accepted).apply()
    }

    fun isAdPreviewEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AD_PREVIEW_ENABLED, true)

    fun setAdPreviewEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AD_PREVIEW_ENABLED, enabled).apply()
    }

    fun isTargetCharging(context: Context, batteryIntent: Intent?): Boolean {
        if (batteryIntent == null) return false
        val plugged = batteryIntent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val isWireless = (plugged and BatteryManager.BATTERY_PLUGGED_WIRELESS) != 0
        if (isWireless) return true
        if (isWiredTestAllowed(context) && plugged != 0) return true
        return false
    }
}

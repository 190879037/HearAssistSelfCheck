package com.paoge.hearassist.selfcheck

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * 权限与 ColorOS 系统设置引导工具类。
 *
 * ColorOS 17 实测注意：
 * - 悬浮窗标准入口（ACTION_MANAGE_OVERLAY_PERMISSION）在 ColorOS 上可能被改写，
 *   因此做了三级兜底：悬浮窗页 → 应用详情页 → 系统设置页。
 * - 电池优化白名单：ColorOS 的「应用耗电管理」不在标准页里时，
 *   退回应用详情页让用户手动进入「电池 → 允许后台运行」。
 */
object PermissionHelper {

    /** Phase 1 所需的全部运行时权限（按系统版本自动裁剪） */
    fun required(context: Context): List<String> = buildList {
        add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Android 12+：蓝牙设备枚举与设备名读取需要（见 Manifest 注释说明）
            add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Android 13+：前台服务通知可见性
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    /** 尚未授权的权限列表 */
    fun missing(context: Context): List<String> = required(context).filter {
        ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
    }

    /** 是否全部已授权 */
    fun allGranted(context: Context): Boolean = missing(context).isEmpty()

    /** 单个权限检查 */
    fun hasPermission(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    /**
     * 枚举已连接的蓝牙输出设备（A2DP 经典蓝牙 + TYPE_BLE_HEADSET 低功耗）。
     * Android 12+ 未授权 BLUETOOTH_CONNECT 时可能抛 SecurityException 或拿不到设备名，
     * 统一兜底返回空列表，由 UI 提示先授权。
     */
    fun listBluetoothOutputs(context: Context): List<AudioDeviceInfo> = try {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        }
    } catch (e: SecurityException) {
        emptyList()
    }

    /** 悬浮窗权限是否已授予（ColorOS 引导用） */
    fun isOverlayGranted(context: Context): Boolean = Settings.canDrawOverlays(context)

    /**
     * 跳转悬浮窗权限设置页。
     * 所有 startActivity 均包裹 try-catch(ActivityNotFoundException) 兜底，
     * 防止 ColorOS 阉割标准入口导致直接崩溃。
     */
    fun openOverlaySettings(context: Context): Boolean {
        val pkgUri = Uri.parse("package:${context.packageName}")
        val intents = listOf(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkgUri),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri),
            Intent(Settings.ACTION_SETTINGS)
        )
        for (intent in intents) {
            try {
                context.startActivity(intent)
                return true
            } catch (_: ActivityNotFoundException) {
                // 尝试下一级兜底入口
            }
        }
        return false
    }

    /** 是否已在电池优化白名单中 */
    fun isIgnoringBatteryOptimizations(context: Context): Boolean =
        (context.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .isIgnoringBatteryOptimizations(context.packageName)

    /** 跳转电池优化白名单设置（标准页 → 应用详情页兜底） */
    fun openBatteryWhitelist(context: Context): Boolean {
        val pkgUri = Uri.parse("package:${context.packageName}")
        val intents = listOf(
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri)
        )
        for (intent in intents) {
            try {
                context.startActivity(intent)
                return true
            } catch (_: ActivityNotFoundException) {
                // 尝试下一级兜底入口
            }
        }
        return false
    }
}

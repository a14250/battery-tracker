package com.battery.tracker.util

import android.app.KeyguardManager
import android.content.Context
import android.os.PowerManager

/**
 * 亮屏 / 解锁状态识别（安卓标准接口，不需要额外权限）。
 *
 * - [isInteractive]：屏幕是否点亮（PowerManager）
 * - [isLocked]：是否还在锁屏（KeyguardManager.isKeyguardLocked）
 *
 * 只有「亮屏且已解锁」才计入亮屏使用时间；数据来源与测试入口在「设置 → 读数自检」。
 */
object ScreenState {

    fun powerManager(context: Context): PowerManager? =
        context.getSystemService(Context.POWER_SERVICE) as? PowerManager

    fun keyguardManager(context: Context): KeyguardManager? =
        context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager

    fun isInteractive(context: Context): Boolean =
        try {
            powerManager(context)?.isInteractive ?: false
        } catch (_: Throwable) {
            false
        }

    fun isLocked(context: Context): Boolean =
        try {
            keyguardManager(context)?.isKeyguardLocked ?: true
        } catch (_: Throwable) {
            true
        }

    fun isDeviceLocked(context: Context): Boolean? =
        try {
            keyguardManager(context)?.isDeviceLocked
        } catch (_: Throwable) {
            null
        }

    /** 系统提供了这两个服务才认为本机可以识别亮屏 / 解锁状态 */
    fun isSupported(context: Context): Boolean =
        powerManager(context) != null && keyguardManager(context) != null

    /** 亮屏且已解锁 */
    fun isScreenOnUnlocked(context: Context): Boolean = isInteractive(context) && !isLocked(context)
}
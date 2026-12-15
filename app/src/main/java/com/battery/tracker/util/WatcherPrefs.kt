package com.battery.tracker.util

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.battery.tracker.watcher.ChargeWatcherService

/** 后台常驻监测开关（插拔充电器不漏记） */
object WatcherPrefs {

    private const val FILE = "watcher"
    private const val KEY_ENABLED = "enabled"

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, enabled).apply()
        if (enabled) {
            start(context)
            ServiceWatchdog.schedule(context)
        } else {
            ServiceWatchdog.cancel(context)
            stop(context)
        }
    }

    fun start(context: Context) {
        try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, ChargeWatcherService::class.java)
            )
        } catch (_: Exception) {
        }
    }

    fun stop(context: Context) {
        try {
            context.stopService(Intent(context, ChargeWatcherService::class.java))
        } catch (_: Exception) {
        }
    }

    /** 应用启动时若开关是开的，确保服务在跑（进程被系统回收后自动拉起） */
    fun ensureRunning(context: Context) {
        if (isEnabled(context)) {
            start(context)
            ServiceWatchdog.schedule(context)
        }
    }
}

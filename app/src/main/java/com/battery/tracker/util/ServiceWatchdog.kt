package com.battery.tracker.util

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.battery.tracker.receiver.ReviveReceiver

/**
 * 定时看门狗：每 15 分钟唤醒一次去确认前台服务还活着。
 * 用的是允许在待机（Doze）中触发的闹钟，锁屏时也能到点。
 */
object ServiceWatchdog {

    private const val INTERVAL_MS = 15L * 60 * 1000

    private fun pending(context: Context): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            1002,
            Intent(context, ReviveReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    fun schedule(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        try {
            val pi = pending(context)
            val triggerAt = System.currentTimeMillis() + INTERVAL_MS
            // 非精确定时不需要「精确闹钟」权限，15 分钟一档对看门狗足够
            am.setInexactRepeating(
                AlarmManager.RTC_WAKEUP, triggerAt, INTERVAL_MS, pi
            )
        } catch (_: Exception) {
        }
    }

    fun cancel(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        try {
            am.cancel(pending(context))
        } catch (_: Exception) {
        }
    }
}

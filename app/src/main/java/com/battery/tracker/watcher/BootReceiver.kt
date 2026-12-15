package com.battery.tracker.watcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.battery.tracker.util.WatcherPrefs

/** 开机/应用更新后，如果开关是开的，自动把常驻服务拉起来 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        try {
            WatcherPrefs.ensureRunning(context)
        } catch (_: Exception) {
        }
    }
}

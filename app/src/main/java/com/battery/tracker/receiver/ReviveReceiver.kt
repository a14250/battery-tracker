package com.battery.tracker.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.battery.tracker.util.WatcherPrefs

/**
 * 看门狗：每 15 分钟被系统唤醒一次，只要「后台常驻」是开着的，
 * 就把前台服务重新拉起来。国产系统（小米/OPPO/vivo）在锁屏后
 * 仍可能杀掉前台服务，靠这个兜底，采样能在被杀后尽快恢复。
 */
class ReviveReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!WatcherPrefs.isEnabled(context)) return
        WatcherPrefs.start(context)
    }
}

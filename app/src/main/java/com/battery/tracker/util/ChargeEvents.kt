package com.battery.tracker.util

import android.content.Context
import com.battery.tracker.BatteryApp

/**
 * 插拔充电器的统一处理：静态广播、动态广播、常驻服务三条路径共用。
 * 只处理「手机」类设备，手表仍走手动会话。
 */
suspend fun handlePlugEvent(context: Context, connected: Boolean) {
    val app = context.applicationContext as? BatteryApp ?: return
    val dao = app.db.dao()
    val battery = readBatteryOnce(context)
    val now = System.currentTimeMillis()
    dao.phoneDevicesOnce().forEach { device ->
        if (connected) {
            if (dao.activeSession(device.id) == null) {
                SessionManager.start(
                    dao, device.id, battery.percent, now,
                    tempC = battery.tempC ?: 0.0,
                    watts = battery.watts ?: 0.0
                )
            }
        } else {
            dao.activeSession(device.id)?.let { session ->
                SessionManager.end(
                    dao, session, battery.percent, now,
                    tempC = battery.tempC ?: 0.0,
                    watts = battery.watts ?: 0.0
                )
            }
        }
    }
}

/** 常驻服务启动时做一次对账：正在充电却没有会话就补一条，已拔电却还开着就收尾 */
suspend fun reconcileWithSystem(context: Context) {
    val app = context.applicationContext as? BatteryApp ?: return
    val dao = app.db.dao()
    val battery = readBatteryOnce(context)
    if (!battery.available) return
    val now = System.currentTimeMillis()
    dao.phoneDevicesOnce().forEach { device ->
        // 有些机型充电中会短暂把 status 报成未充电（温控暂停），
        // 用「status 充电中 或 仍插着线」判定，避免误把会话结束掉
        SessionManager.reconcile(
            dao, device.id, battery.percent,
            charging = battery.charging || battery.plugged,
            now = now
        )
    }
}

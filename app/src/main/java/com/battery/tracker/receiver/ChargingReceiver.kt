package com.battery.tracker.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.battery.tracker.util.handlePlugEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

private val lastConnectAt = AtomicLong(0L)
private val lastDisconnectAt = AtomicLong(0L)

/** 插拔充电器广播：自动开始/结束充电会话（手机设备） */
class ChargingReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_POWER_CONNECTED && action != Intent.ACTION_POWER_DISCONNECTED) return
        val connected = action == Intent.ACTION_POWER_CONNECTED

        // 同一事件会被静态广播、Application、前台服务三处重复收到，3 秒内只处理第一次，
        // 避免并发插入出现多条一模一样的充电记录
        val now = System.currentTimeMillis()
        val prev = if (connected) lastConnectAt.getAndSet(now) else lastDisconnectAt.getAndSet(now)
        if (prev != 0L && now - prev < 3_000L) return

        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                handlePlugEvent(context, connected)
            } catch (_: Exception) {
                // 广播内失败不影响系统，下次打开应用会对账补齐
            } finally {
                pending.finish()
            }
        }
    }
}

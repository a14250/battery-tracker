package com.battery.tracker.util

import com.battery.tracker.data.BatteryDao
import com.battery.tracker.data.BatteryRecord
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

object SessionManager {

    /** 记录每台设备上一次已知的充电状态，用于识别「刚插上 / 刚拔掉」 */
    private val chargingStates = LinkedHashMap<Long, Boolean>()

    /** 串行化开始/结束，避免多处广播并发各插一条 */
    private val gate = Mutex()

    /** 开始一次充电会话（插电那一刻） */
    suspend fun start(
        dao: BatteryDao,
        deviceId: Long,
        percent: Int,
        time: Long = System.currentTimeMillis(),
        tempC: Double = 0.0,
        watts: Double = 0.0
    ): Long = gate.withLock {
        val existing = dao.activeSession(deviceId)
        if (existing != null) return@withLock existing.id

        // 去抖 1：90 秒内刚建过会话（哪怕已经结束）也视作同一次插电，不再新建
        val latest = dao.latestRecord(deviceId)
        if (latest != null && time >= latest.chargeStartTime && time - latest.chargeStartTime < 90_000L) {
            return@withLock latest.id
        }
        // 去抖 2：刚结束不到 5 分钟且电量几乎没变，说明是用户手动结束后系统又上报了一次，
        // 不要重复建记录
        if (latest != null && latest.chargeEndTime > 0 && time - latest.chargeEndTime in 0..300_000L &&
            kotlin.math.abs(latest.afterBattery - percent) <= 3
        ) {
            return@withLock latest.id
        }

        chargingStates[deviceId] = true
        dao.insertRecord(
            BatteryRecord(
                deviceId = deviceId,
                chargeEndTime = 0,
                afterBattery = 0,
                chargeStartTime = time,
                beforeBattery = percent.coerceIn(0, 100),
                startTempC = tempC,
                startWatts = watts
            )
        )
    }

    /** 结束充电会话（拔电那一刻）。同时按容量标定口径算好「充入 mAh」落库 */
    suspend fun end(
        dao: BatteryDao,
        session: BatteryRecord,
        percent: Int,
        time: Long = System.currentTimeMillis(),
        tempC: Double = 0.0,
        watts: Double = 0.0
    ) = gate.withLock {
        if (session.chargeEndTime > 0L) return@withLock
        chargingStates[session.deviceId] = false
        val p = percent.coerceIn(0, 100)
        // 充入 mAh：电量计差值 > 标定容量 × 电量增幅 > 电流积分（详见 CapacityStats）
        val charged = try {
            val samples = dao.samplesOf(session.id)
            CapacityStats.chargedMah(samples, session.beforeBattery, p) ?: 0.0
        } catch (_: Exception) {
            0.0
        }
        dao.finishSession(session.id, time, p, tempC, watts, charged)
    }

    /**
     * 根据系统充电状态自动对账，只在「状态发生变化」时动作：
     * 使用中 → 充电中：自动开始；充电中 → 使用中：自动结束。
     * 用户手动结束后即使充电器还插着，也不会再次自动开始。
     */
    suspend fun reconcile(
        dao: BatteryDao,
        deviceId: Long,
        percent: Int,
        charging: Boolean,
        now: Long = System.currentTimeMillis()
    ) {
        if (percent !in 0..100) return
        val previous = chargingStates[deviceId]
        chargingStates[deviceId] = charging
        val active = dao.activeSession(deviceId)

        if (charging) {
            val justPlugged = previous == null || previous == false
            if (justPlugged && active == null) start(dao, deviceId, percent, now)
        } else {
            val justUnplugged = previous == null || previous == true
            if (justUnplugged && active != null && now - active.chargeStartTime > 60_000L) {
                end(dao, active, percent, now)
            }
        }
    }
}

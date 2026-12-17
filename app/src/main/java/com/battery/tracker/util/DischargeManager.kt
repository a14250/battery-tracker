package com.battery.tracker.util

import com.battery.tracker.data.BatteryDao
import com.battery.tracker.data.DischargeRecord
import com.battery.tracker.data.DischargeSample
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs

/**
 * 耗电会话管理（本机手机专用）：拔电 / 结束充电后自动静默开始，插电 / 开始充电时自动结束。
 * 和 [SessionManager] 一样串行化，避免广播和常驻服务同时操作插出两条记录。
 */
object DischargeManager {

    private val gate = Mutex()

    /**
     * 进行中会话的运行态（只在内存里）：累计功率和 / 有效点数 / 峰值 / 亮屏秒数 / 采样数 / 上一点时间。
     * 采样点仍然每 10 秒写一行（精度不变），但记录汇总行改为每 60 秒才 UPDATE 一次，
     * 把每 10 秒 1 写放大成 1 写 + 每 60 秒 1 写入，并省掉每次采样前的两次查询。
     */
    private class Running(
        val id: Long,
        var wattsSum: Double,
        var wattsCount: Int,
        var peakWatts: Double,
        var drainedMah: Double,
        var screenOnSec: Long,
        var startCounterUAh: Long,
        var count: Int,
        var lastTs: Long,
        var lastScreenOn: Boolean
    )

    private var running: Running? = null

    /** 开始一条耗电记录；已有进行中的直接返回它 */
    suspend fun start(
        dao: BatteryDao,
        deviceId: Long,
        percent: Int,
        time: Long = System.currentTimeMillis(),
        chargeCounterUAh: Long? = null
    ): DischargeRecord = gate.withLock {
        dao.activeDischarge(deviceId)?.let { return@withLock it }
        val p = percent.coerceIn(0, 100)
        val rec = DischargeRecord(
            deviceId = deviceId,
            startTime = time,
            startPercent = p,
            endPercent = p,
            startCounterUAh = chargeCounterUAh ?: 0L
        )
        val id = dao.insertDischargeRecord(rec)
        running = null
        rec.copy(id = id)
    }

    /**
     * 静默记一笔（约每 10 秒一次）：写入采样点；记录汇总值在内存里累计，首点与每 60 秒落库一次。
     */
    suspend fun sample(
        dao: BatteryDao,
        record: DischargeRecord,
        state: DeviceBattery,
        ts: Long,
        screenOn: Boolean
    ) {
        if (state.percent !in 0..100) return
        gate.withLock {
            val latest = dao.activeDischarge(record.deviceId) ?: return
            if (latest.id != record.id) return
            val w = state.watts?.let { abs(it) }?.takeIf { it in 0.01..60.0 } ?: 0.0
            val cc = state.chargeCounterUAh ?: 0L

            var st = running
            if (st == null || st.id != latest.id) {
                // 进程重启 / 中途接管：从已落库的采样重建运行态（每个会话最多发生一次）
                val existing = dao.dischargeSamplesOf(latest.id)
                var wSum = 0.0
                var wCnt = 0
                var peak = latest.peakWatts
                var screen = 0L
                var prevTs = 0L
                var prevScreen = false
                existing.forEach { sm ->
                    if (sm.watts > 0.02) {
                        wSum += sm.watts
                        wCnt++
                    }
                    if (sm.watts > peak) peak = sm.watts
                    if (prevTs > 0 && prevScreen) {
                        screen += (sm.ts - prevTs).coerceIn(0L, 30_000L) / 1000L
                    }
                    prevTs = sm.ts
                    prevScreen = sm.screenOn
                }
                st = Running(
                    id = latest.id,
                    wattsSum = wSum,
                    wattsCount = wCnt,
                    peakWatts = peak,
                    drainedMah = latest.drainedMah,
                    screenOnSec = maxOf(screen, latest.screenOnSec),
                    startCounterUAh = if (latest.startCounterUAh > 0) latest.startCounterUAh else cc,
                    count = existing.size,
                    lastTs = prevTs,
                    lastScreenOn = prevScreen
                )
                running = st
            }

            val cur = st
            cur.count += 1
            if (w > 0.02) {
                cur.wattsSum += w
                cur.wattsCount += 1
            }
            if (w > cur.peakWatts) cur.peakWatts = w
            if (cur.startCounterUAh <= 0L) cur.startCounterUAh = cc
            if (cur.startCounterUAh > 0 && cc > 0 && cur.startCounterUAh > cc) {
                cur.drainedMah = (cur.startCounterUAh - cc) / 1000.0
            }
            if (cur.lastTs > 0 && cur.lastScreenOn) {
                cur.screenOnSec += (ts - cur.lastTs).coerceIn(0L, 30_000L) / 1000L
            }
            cur.lastTs = ts
            cur.lastScreenOn = screenOn

            dao.insertDischargeSample(
                DischargeSample(
                    sessionId = cur.id,
                    deviceId = latest.deviceId,
                    ts = ts,
                    percent = state.percent,
                    watts = w,
                    tempC = state.tempC ?: 0.0,
                    currentA = state.currentA ?: 0.0,
                    chargeCounterUAh = cc,
                    screenOn = screenOn
                )
            )

            // 首点和每 60 秒更新一次记录汇总；最终结束时还会按全部采样重算，精度不受影响
            if (cur.count == 1 || cur.count % PROGRESS_EVERY_SAMPLES == 0) {
                val avg = if (cur.wattsCount > 0) cur.wattsSum / cur.wattsCount else 0.0
                dao.updateDischargeProgress(
                    id = cur.id,
                    percent = state.percent,
                    avgWatts = avg,
                    peakWatts = cur.peakWatts,
                    drainedMah = cur.drainedMah,
                    screenOnSec = cur.screenOnSec,
                    startCounterUAh = cur.startCounterUAh,
                    sampleCount = cur.count
                )
            }
        }
    }

    /** 结束耗电记录：按采样重算平均值，并用电量计 / 标定容量折算出耗电 mAh */
    suspend fun end(
        dao: BatteryDao,
        record: DischargeRecord,
        percent: Int,
        time: Long = System.currentTimeMillis(),
        calibratedFullMah: Double? = null
    ) {
        gate.withLock {
            val latest = dao.activeDischarge(record.deviceId) ?: return
            if (latest.id != record.id) return
            val p = percent.coerceIn(0, 100)
            val samples = dao.dischargeSamplesOf(latest.id)
            val watts = samples.map { it.watts }.filter { it > 0.02 }
            val avg = if (watts.isNotEmpty()) watts.average() else latest.avgWatts
            val peak = maxOf(latest.peakWatts, watts.maxOrNull() ?: 0.0)
            var drained = CapacityStats.drainedMah(samples, latest.startPercent, p, calibratedFullMah) ?: 0.0
            if (drained <= 0.01) {
                val dPct = latest.startPercent - p
                if (dPct > 0 && calibratedFullMah != null && calibratedFullMah > 0.0) {
                    drained = calibratedFullMah * dPct / 100.0
                }
            }
            if (drained <= 0.01) drained = latest.drainedMah
            // 汇总行的亮屏秒数取「内存累计」与「已落库」的较大者，避免最后不足 60 秒的尾巴丢掉
            val screen = maxOf(latest.screenOnSec, running?.takeIf { it.id == latest.id }?.screenOnSec ?: 0L)
            dao.finishDischarge(
                id = latest.id,
                endTime = time,
                percent = p,
                avgWatts = avg,
                peakWatts = peak,
                drainedMah = drained,
                screenOnSec = screen,
                sampleCount = maxOf(latest.sampleCount, samples.size)
            )
            running = null
        }
    }

    /** 每多少拍（10 秒一拍）更新一次记录汇总行 = 60 秒 */
    private const val PROGRESS_EVERY_SAMPLES = 6
}

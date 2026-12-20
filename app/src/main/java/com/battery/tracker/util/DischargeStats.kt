package com.battery.tracker.util

import com.battery.tracker.data.BatteryRecord
import com.battery.tracker.data.ChargeSample
import com.battery.tracker.data.DischargeRecord
import com.battery.tracker.data.DischargeSample
import java.util.Calendar

/** 今日耗电曲线上的一个点：percent + 所属会话 + 充电 / 耗电 */
data class DayPoint(
    val ts: Long,
    val percent: Int,
    val sessionId: Long,
    val charging: Boolean
)

/** 今日耗电统计（本机） */
data class TodayDischarge(
    val dayStart: Long,
    /**
     * 曲线起点：最近一次充到 ≥79% 的充电结束时刻（拔电那一刻）；
     * 今天还没有这样的充电时退回今天 00:00。
     */
    val windowStart: Long,
    /** 今天已使用（耗电会话与今天重叠的时长，含进行中的一段） */
    val usedMillis: Long,
    /** 上次充电后已使用（耗电会话与 [windowStart, 现在] 重叠的时长，含进行中的一段） */
    val sinceResetMillis: Long,
    /** 亮屏使用（秒）；null 表示本机识别不到亮屏 / 解锁状态 */
    val screenOnMillis: Long?,
    /**
     * 单日耗电（%）：今天各段耗电会话里电量下降之和，不扣充电补回来的。
     * 一天里充过电的话可以超过 100%（例如两段 45% + 两段 30% = 150%），所以不设上限。
     */
    val drainedPercent: Int,
    /** 今天充电次数（按充电开始时间计） */
    val chargeCount: Int,
    val points: List<DayPoint>
)

/** 今天 00:00 的时间戳（本地时区） */
fun startOfToday(now: Long): Long {
    val cal = Calendar.getInstance()
    cal.timeInMillis = now
    cal.set(Calendar.HOUR_OF_DAY, 0)
    cal.set(Calendar.MINUTE, 0)
    cal.set(Calendar.SECOND, 0)
    cal.set(Calendar.MILLISECOND, 0)
    return cal.timeInMillis
}

/**
 * 汇总今天的耗电：
 * - 已使用 = Σ 耗电会话落在 [今天 00:00, 现在] 的时长（进行中的算到现在）；
 * - 单日耗电 = Σ 各段耗电会话的电量降幅；
 * - 亮屏使用 = 采样里相邻两点都处于「亮屏且已解锁」的时间（间隔过大视为熄屏睡过去了，不计）；
 * - 充电次数 = 开始时间落在今天的充电会话数；
 * - 曲线 = 今天的充电采样 + 耗电采样 + 各会话起止锚点。
 *
 * @param windowStart 曲线 / 已使用时长的起点，默认今天 00:00（见 [chargeCycleStart]）
 * @param chargeRecords 包含进行中的充电会话
 */
fun computeTodayDischarge(
    now: Long,
    dayStart: Long,
    windowStart: Long = dayStart,
    chargeRecords: List<BatteryRecord>,
    dischargeRecords: List<DischargeRecord>,
    chargeSamples: List<ChargeSample>,
    dischargeSamples: List<DischargeSample>,
    screenSupported: Boolean,
    currentPercent: Int? = null
): TodayDischarge {
    val disBySession = dischargeSamples.groupBy { it.sessionId }
    var used = 0L
    var sinceReset = 0L
    var drained = 0.0
    val winFrom = minOf(windowStart, now)

    dischargeRecords.forEach { r ->
        val end = if (r.endTime > 0) r.endTime else now
        if (end <= dayStart || r.startTime >= now) return@forEach
        val from = maxOf(r.startTime, dayStart)
        val to = minOf(end, now)
        if (to > from) used += to - from

        val ss = disBySession[r.id].orEmpty().filter { it.ts in dayStart..now }.sortedBy { it.ts }
        val startPct = if (r.startTime >= dayStart) r.startPercent
        else ss.firstOrNull()?.percent ?: r.startPercent
        val endPct = if (r.endTime in 1..now) r.endPercent
        else ss.lastOrNull()?.percent ?: currentPercent ?: r.startPercent
        val drop = startPct - endPct
        if (drop > 0) drained += drop
    }

    // 「上次充电后已使用」= 距上次充电到达 ≥79% 的时刻到现在的墙钟时长，
    // 跨天也算，不局限于今天；中间没有耗电会话 / 没有采样（App 被清退、静置）也照算，
    // 这样大数字和曲线横轴（0h…Nh）口径一致。
    if (windowStart > 0 && now > winFrom) {
        sinceReset = now - winFrom
    }

    // 亮屏使用
    var screenMs: Long? = null
    if (screenSupported) {
        var sum = 0L
        disBySession.forEach { (sid, list) ->
            val inDay = list.filter { it.ts in dayStart..now }.sortedBy { it.ts }
            for (i in 1 until inDay.size) {
                val a = inDay[i - 1]
                val b = inDay[i]
                if (a.screenOn) {
                    val dt = b.ts - a.ts
                    if (dt in 1..30_000L) sum += dt
                }
            }
            val rec = dischargeRecords.firstOrNull { it.id == sid }
            val last = inDay.lastOrNull()
            if (rec != null && rec.endTime == 0L && last != null && last.screenOn) {
                val dt = now - last.ts
                if (dt in 1..15_000L) sum += dt
            }
        }
        screenMs = sum
    }

    var chargeCount = 0
    chargeRecords.forEach { r ->
        val t = if (r.chargeStartTime > 0) r.chargeStartTime else r.chargeEndTime
        if (t in dayStart..now) chargeCount++
    }

    // 曲线点（从 windowStart 起）
    val winStart = minOf(windowStart, now)
    val pts = ArrayList<DayPoint>()
    chargeRecords.forEach { r ->
        val start = if (r.chargeStartTime > 0) r.chargeStartTime else r.chargeEndTime
        if (start in winStart..now && r.beforeBattery in 0..100) {
            pts.add(DayPoint(start, r.beforeBattery, r.id, charging = true))
        }
        if (r.chargeEndTime in (winStart + 1)..now && r.afterBattery in 0..100) {
            pts.add(DayPoint(r.chargeEndTime, r.afterBattery, r.id, charging = true))
        }
    }
    chargeSamples.forEach {
        if (it.percent in 0..100 && it.ts in winStart..now) {
            pts.add(DayPoint(it.ts, it.percent, it.sessionId, charging = true))
        }
    }
    dischargeRecords.forEach { r ->
        if (r.startTime in winStart..now && r.startPercent in 0..100) {
            pts.add(DayPoint(r.startTime, r.startPercent, r.id, charging = false))
        }
        if (r.endTime in (winStart + 1)..now && r.endPercent in 0..100) {
            pts.add(DayPoint(r.endTime, r.endPercent, r.id, charging = false))
        }
    }
    dischargeSamples.forEach {
        if (it.percent in 0..100 && it.ts in winStart..now) {
            pts.add(DayPoint(it.ts, it.percent, it.sessionId, charging = false))
        }
    }
    pts.sortWith(compareBy<DayPoint> { it.ts }.thenBy { it.charging })

    return TodayDischarge(
        dayStart = dayStart,
        windowStart = winStart,
        usedMillis = used,
        sinceResetMillis = sinceReset,
        screenOnMillis = screenMs,
        drainedPercent = Math.round(drained).toInt().coerceAtLeast(0),
        chargeCount = chargeCount,
        points = pts
    )
}

/** 一次「充到 ≥79% 再放电」的判定线（按电量计口径的满电百分比） */
const val CHARGE_CYCLE_RESET_PERCENT = 79

/**
 * 上次充电后曲线的起点：
 * 取最近一次「充电过程中到达过 ≥79%」的充电记录。
 *
 * 判定口径是「到达 79%」，不是「充入 79%」：
 * - 优先看这次充电的采样，找到第一个 percent ≥79% 的时刻，用它当起点；
 * - 没有采样（老记录 / 手动记录）就退回拔电时的 afterBattery ≥79%。
 *
 * 注意：只认时间上早于现在的已结束充电（chargeEndTime > 0），
 * 正在充电的会话还没「到达后开始用」，不能当起点。
 * 找到就返回该时间戳，找不到（最近一次充电没到过这么高）返回 null。
 */
fun chargeCycleStart(
    records: List<BatteryRecord>,
    chargeSamples: List<ChargeSample>,
    now: Long
): Long? {
    // 充电采样按会话分组，找每个会话第一次到达 ≥79% 的时刻
    val reachedBySession: Map<Long, Long> = chargeSamples
        .filter { it.percent >= CHARGE_CYCLE_RESET_PERCENT && it.ts in 1..now }
        .groupBy { it.sessionId }
        .mapValues { (_, list) -> list.minOf { it.ts } }

    return records.asSequence()
        .filter { it.chargeEndTime > 0 && it.chargeEndTime in 1..now }
        .map { rec ->
            val sampleReached = reachedBySession[rec.id]
            when {
                sampleReached != null -> sampleReached
                rec.afterBattery >= CHARGE_CYCLE_RESET_PERCENT -> rec.chargeEndTime
                else -> 0L
            }
        }
        .filter { it in 1..now }
        .maxOrNull()
}

/** 「2时51分」用的大号样式数据：小时、分钟 */
fun splitHoursMinutes(millis: Long): Pair<Int, Int> {
    val totalMin = (millis.coerceAtLeast(0L) / 60_000L).toInt()
    return totalMin / 60 to totalMin % 60
}
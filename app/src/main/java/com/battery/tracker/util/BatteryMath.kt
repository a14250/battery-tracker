package com.battery.tracker.util

import com.battery.tracker.data.BatteryRecord
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

fun formatTime(ts: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(ts))

/** 图表 X 轴用的短时钟（HH:mm） */
fun formatClock(ts: Long): String =
    SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(ts))

/** 图表 X 轴刻度时间（精确到秒） */
fun formatAxisTime(ts: Long): String =
    SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(Date(ts))

fun formatAgo(ts: Long, now: Long = System.currentTimeMillis()): String {
    val diff = now - ts
    if (diff < 0) return "刚刚"
    val totalMin = TimeUnit.MILLISECONDS.toMinutes(diff)
    if (totalMin < 1) return "刚刚"
    val days = totalMin / 1440
    val remMin = totalMin % 1440
    val h = remMin / 60
    val m = remMin % 60
    return when {
        days > 0 -> "${days} 天 ${h} 小时前"
        h > 0 -> "${h} 小时 ${m} 分前"
        else -> "${totalMin} 分钟前"
    }
}

fun hoursBetween(from: Long, to: Long): Double = (to - from) / 3_600_000.0

fun formatHours(hours: Double): String {
    if (hours <= 0.0) return "--"
    val totalMinutes = (hours * 60).toInt()
    val days = totalMinutes / 1440
    val remMinutes = totalMinutes % 1440
    val h = remMinutes / 60
    val m = remMinutes % 60
    return when {
        days > 0 -> if (h > 0) "${days} 天 ${h} 小时" else "${days} 天"
        h > 0 -> "${h} 小时 ${m} 分"
        else -> "${m} 分钟"
    }
}

/** 一个「使用周期」：上次拔电 → 本次插电 */
data class Cycle(
    val usedHours: Double,
    val drainedPercent: Int,
    val percentPerHour: Double,
    val estimatedFullHours: Double,
    val includesChargeTime: Boolean,
    val endTime: Long
)

data class EnduranceSummary(
    val cycles: List<Cycle>,
    val avgPercentPerHour: Double?,
    val lastCycle: Cycle?,
    val validCycleCount: Int
)

/**
 * 真实续航计算：
 * 消耗电量 = 上次拔电时电量 - 本次插电时电量
 * 使用时长 = 本次插电时间 - 上次拔电时间（没填插电时间则用本次拔电时间，含充电耗时）
 */
fun analyze(records: List<BatteryRecord>): EnduranceSummary {
    val cycles = ArrayList<Cycle>()
    for (i in 0 until records.size - 1) {
        val newer = records[i]
        val older = records[i + 1]
        if (newer.beforeBattery <= 0 || older.afterBattery <= 0) continue
        val drained = older.afterBattery - newer.beforeBattery
        val usableHours: Double
        val includesCharge: Boolean
        if (newer.chargeStartTime > older.chargeEndTime && older.chargeEndTime > 0) {
            usableHours = hoursBetween(older.chargeEndTime, newer.chargeStartTime)
            includesCharge = false
        } else {
            usableHours = hoursBetween(older.chargeEndTime, newer.chargeEndTime)
            includesCharge = true
        }
        if (drained <= 0 || usableHours <= 0.05) continue
        val rate = drained / usableHours
        if (rate <= 0.05 || rate > 60.0) continue
        cycles.add(
            Cycle(
                usedHours = usableHours,
                drainedPercent = drained,
                percentPerHour = rate,
                estimatedFullHours = 100.0 / rate,
                includesChargeTime = includesCharge,
                endTime = newer.chargeEndTime
            )
        )
    }
    val totalHours = cycles.sumOf { it.usedHours }
    val totalDrain = cycles.sumOf { it.drainedPercent }
    val avg = if (totalHours > 0.0) totalDrain / totalHours else null
    return EnduranceSummary(cycles, avg, cycles.firstOrNull(), cycles.size)
}

/** 从 current 电量用到 target 电量还需要多少小时 */
fun hoursUntil(rate: Double?, current: Int, target: Int): Double? {
    if (rate == null || rate <= 0.0 || current <= 0) return null
    val delta = (current - target).toDouble()
    if (delta <= 0.0) return 0.0
    return delta / rate
}

/** 预计下次需要充电的时间点 */
fun predictNextChargeTime(now: Long, rate: Double?, current: Int, target: Int): Long? {
    val h = hoursUntil(rate, current, target) ?: return null
    return now + (h * 3_600_000.0).toLong()
}

/**
 * 没有实时电量读数的设备（手表、平板、耳机盒等）回推当前电量。
 *
 * 手上没有这块设备的电量计，只能用「最近一次拔电电量」当锚点，
 * 乘上耗电速率推算到此刻还剩多少。锚点越新越准；
 * 电量回推到 0 就截断，表示「按这个速率早该充了」。
 *
 * 优化点（v1.39）：
 * 1. 速率不再只用全局平均，优先用最近一个有效周期的速率，全局平均做兜底，
 *    避免早期异常周期把长期平均拉偏；
 * 2. 锚点之后的时间越长，对历史速率的可信度越低，按时间做指数衰减，
 *    防止静置很久后被线性外推成离谱的负值；
 * 3. 超过「按锚点电量 + 平均速率可支撑时长」的 1.5 倍仍未记录新周期，
 *    直接判定为「早该充电」，回推值压到 0，不再硬算。
 *
 * @param anchorPercent 最近一次拔电时的电量（1..100）
 * @param anchorTs 最近一次拔电的时间戳
 * @param recentRate 最近一个有效周期的耗电速率（%/h），没有则传 null
 * @param avgRate 全部有效周期的平均耗电速率（%/h）
 */
fun estimatedPercentSince(
    anchorPercent: Int,
    anchorTs: Long,
    recentRate: Double?,
    avgRate: Double?,
    now: Long
): Int? {
    if (anchorPercent !in 1..100) return null
    val rate = recentRate?.takeIf { it > 0.0 } ?: avgRate?.takeIf { it > 0.0 } ?: return null
    if (anchorTs <= 0L || now <= anchorTs) return anchorPercent
    val elapsedH = hoursBetween(anchorTs, now)
    // 衰减：锚点越久，越不敢完全相信历史速率；半衰期 72 小时
    val weight = Math.exp(-elapsedH / 72.0)
    val effectiveRate = rate * (0.55 + 0.45 * weight)
    val dropped = effectiveRate * elapsedH
    // 理论可撑时长：按锚点电量 / 平均速率；超过 1.5 倍还没新记录就视为该充了
    val avg = avgRate?.takeIf { it > 0.0 } ?: rate
    val maxHours = (anchorPercent / avg) * 1.5
    if (elapsedH > maxHours) return 0
    return (anchorPercent - dropped).coerceIn(0.0, 100.0).toInt()
}

fun buildTimestamp(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long {
    val cal = Calendar.getInstance()
    cal.set(Calendar.YEAR, year)
    cal.set(Calendar.MONTH, month - 1)
    cal.set(Calendar.DAY_OF_MONTH, day.coerceIn(1, 31))
    cal.set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
    cal.set(Calendar.MINUTE, minute.coerceIn(0, 59))
    cal.set(Calendar.SECOND, 0)
    cal.set(Calendar.MILLISECOND, 0)
    if (cal.get(Calendar.DAY_OF_MONTH) != day.coerceIn(1, 31)) {
        cal.set(Calendar.DAY_OF_MONTH, 1)
    }
    return cal.timeInMillis
}

fun parts(ts: Long): IntArray {
    val cal = Calendar.getInstance()
    cal.timeInMillis = ts
    return intArrayOf(
        cal.get(Calendar.YEAR),
        cal.get(Calendar.MONTH) + 1,
        cal.get(Calendar.DAY_OF_MONTH),
        cal.get(Calendar.HOUR_OF_DAY),
        cal.get(Calendar.MINUTE)
    )
}

/** 锂电池标称电压，用于 mAh → Wh 换算 */
const val CELL_NOMINAL_VOLTAGE = 3.85

/**
 * 电池实际能量（Wh）：可用容量 × 标称电压。
 * 容量用容量标定出的综合容量（没有标定时退回用户填写的标称容量），
 * v1.32 起不再乘用户手填的健康度 —— 健康度改为标定结果，不参与功率计算。
 */
fun batteryWh(effectiveMah: Double): Double {
    if (effectiveMah <= 0.0) return 0.0
    return effectiveMah * CELL_NOMINAL_VOLTAGE / 1000.0
}

/** 单次充电的平均功率（W）：补充能量 ÷ 充电时长 */
fun chargeWatts(record: BatteryRecord, effectiveMah: Double): Double? {
    if (record.chargeStartTime <= 0 || record.chargeEndTime <= record.chargeStartTime) return null
    val hours = hoursBetween(record.chargeStartTime, record.chargeEndTime)
    if (hours < 0.02) return null
    val delta = record.afterBattery - record.beforeBattery
    if (delta <= 0) return null
    val wh = batteryWh(effectiveMah) * delta / 100.0
    if (wh <= 0.0) return null
    val watts = wh / hours
    if (watts <= 0.0 || watts > 500.0) return null
    return watts
}

/** 所有已完成记录的平均充电功率（按充电时长加权） */
fun avgChargeWatts(records: List<BatteryRecord>, effectiveMah: Double): Double? {
    var totalWh = 0.0
    var totalHours = 0.0
    records.forEach { r ->
        if (r.chargeStartTime <= 0 || r.chargeEndTime <= r.chargeStartTime) return@forEach
        val hours = hoursBetween(r.chargeStartTime, r.chargeEndTime)
        if (hours < 0.02) return@forEach
        val delta = r.afterBattery - r.beforeBattery
        if (delta <= 0) return@forEach
        val wh = batteryWh(effectiveMah) * delta / 100.0
        if (wh <= 0.0) return@forEach
        totalWh += wh
        totalHours += hours
    }
    if (totalHours <= 0.0) return null
    val w = totalWh / totalHours
    return if (w in 0.1..500.0) w else null
}

fun formatWatts(w: Double?): String =
    if (w == null) "--" else if (w >= 100) "%.0f W".format(w) else "%.1f W".format(w)

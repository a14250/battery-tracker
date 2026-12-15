package com.battery.tracker.util

import com.battery.tracker.data.ChargeSample
import kotlin.math.abs

/**
 * 电池容量标定：把「电量计口径」和「电流积分口径」摆到一起，用两者的比值判断谁在说谎。
 *
 * 背景（2026-12 实测，75 次充电、9.6 万采样点）：
 * 单靠百分比反推容量，结果永远比标称低 12%–19%，但分不清是电池衰减、
 * 百分比不满格，还是电流读数偏低 —— 三种原因在单一数据里无法区分。
 * 电量计读数（CHARGE_COUNTER，µAh）由库仑计自己维护，不经百分比取整，
 * 拿它当尺子才能把这三者拆开。
 *
 * 判读规则：
 * - [ratio] ≈ 1（0.95–1.05）→ 电流读数可信，容量取电量计口径。
 * - [ratio] 明显小于 1 → 本机电流读数系统性偏低，容量仍以电量计为准，
 *   但界面上的功率/电流需要提示「受本机读数偏差影响」。
 * - [ratio] 明显大于 1 → 电流读数偏高（少见），同样以电量计为准。
 */
object CapacityCalibration {

    /** 单次会话的标定结果 */
    data class Result(
        /** 电量计口径的满电容量（mAh），null 表示本机不提供电量计 */
        val gaugeFullMah: Double?,
        /** 电流积分口径的满电容量（mAh） */
        val integratedFullMah: Double?,
        /** 本段内电量计变化量（mAh），null 表示不可用 */
        val gaugeDeltaMah: Double?,
        /** 本段内电流积分量（mAh） */
        val integratedMah: Double?,
        /** 积分量 ÷ 电量计变化量；1 表示两者一致 */
        val ratio: Double?,
        /** 参与计算的采样点数 */
        val samples: Int,
        /** 被跳过的断档次数（间隔 > 3s） */
        val gaps: Int,
        /** 区间起点 / 终点电量 */
        val percentFrom: Int,
        val percentTo: Int
    ) {
        val usable: Boolean
            get() = integratedFullMah != null && percentTo - percentFrom >= 3 && samples >= 60
    }

    private const val MAX_GAP_MS = 3_000L

    /**
     * 用「当下这一刻」的电量计读数反推满电容量（mAh）。
     *
     * 这是唯一不依赖历史采样、装完就能出数的口径：库仑计给的是绝对值，
     * 除以当前百分比就是满电容量。代价是百分比只到整数，94% 时误差约 ±0.5%。
     *
     * @param counterUAh 当前 CHARGE_COUNTER（µAh），null / 非正数表示本机没有
     * @param percent 当前电量（1..100）
     */
    fun instantFullMah(counterUAh: Long?, percent: Int): Double? {
        if (counterUAh == null || counterUAh <= 0L) return null
        if (percent !in 1..100) return null
        return counterUAh / 1000.0 / percent * 100.0
    }

    /**
     * 标定一次会话。
     *
     * @param nominalMah 用户填写的标称容量，仅用于计算健康度，不参与测量
     */
    fun analyze(samples: List<ChargeSample>, nominalMah: Int = 0): Result? {
        val valid = samples.filter { it.currentA > 0 }
        if (valid.size < 60) return null

        // 只用最长的一段连续采样（中间断电/锁屏断档的分段不能拼起来积分）
        var best = mutableListOf<ChargeSample>()
        var cur = mutableListOf(valid.first())
        var gaps = 0
        for (i in 1 until valid.size) {
            val dt = valid[i].ts - valid[i - 1].ts
            if (dt in 1..MAX_GAP_MS) {
                cur.add(valid[i])
            } else {
                gaps++
                if (cur.size > best.size) best = cur
                cur = mutableListOf(valid[i])
            }
        }
        if (cur.size > best.size) best = cur
        val seg = best
        if (seg.size < 60) return null

        val pFrom = seg.first().percent
        val pTo = seg.last().percent
        val dPct = pTo - pFrom
        if (dPct < 3) return null

        // 电流梯形积分 → mAh（注意 ts 是毫秒）
        var integrated = 0.0
        for (i in 1 until seg.size) {
            val dtH = (seg[i].ts - seg[i - 1].ts) / 1000.0 / 3600.0
            integrated += (seg[i].currentA + seg[i - 1].currentA) / 2 * dtH * 1000.0
        }

        // 电量计变化量：取该段首尾都有读数的那部分
        val counters = seg.map { it.chargeCounterUAh }.filter { it > 0 }
        val gaugeDelta: Double? =
            if (counters.size >= seg.size / 2) {
                val first = seg.firstOrNull { it.chargeCounterUAh > 0 }?.chargeCounterUAh
                val last = seg.lastOrNull { it.chargeCounterUAh > 0 }?.chargeCounterUAh
                if (first != null && last != null && last > first) (last - first) / 1000.0 else null
            } else null

        val integratedFull = integrated / dPct * 100.0

        // 电量计口径的满电容量：用该段末尾的电量计读数 ÷ 当前百分比
        val lastWithCounter = seg.lastOrNull { it.chargeCounterUAh > 0 }
        val gaugeFull = lastWithCounter?.let {
            if (it.percent in 1..100) it.chargeCounterUAh / 1000.0 / it.percent * 100.0 else null
        }

        val ratio = if (gaugeDelta != null && gaugeDelta > 0) integrated / gaugeDelta else null

        return Result(
            gaugeFullMah = gaugeFull,
            integratedFullMah = integratedFull,
            gaugeDeltaMah = gaugeDelta,
            integratedMah = integrated,
            ratio = ratio,
            samples = seg.size,
            gaps = gaps,
            percentFrom = pFrom,
            percentTo = pTo
        )
    }

    /**
     * 多次会话汇总：取中位数，避免单次异常值带偏。
     */
    fun summarize(results: List<Result>): Summary {
        val gauges = results.mapNotNull { it.gaugeFullMah }.filter { it > 0 }
        val integrals = results.mapNotNull { it.integratedFullMah }.filter { it > 0 }
        val ratios = results.mapNotNull { it.ratio }.filter { it > 0 }
        return Summary(
            count = results.size,
            historyHadCounter = gauges.isNotEmpty() || ratios.isNotEmpty(),
            gaugeFullMah = median(gauges),
            integratedFullMah = median(integrals),
            ratio = median(ratios),
            spreadPercent = spread(integrals)
        )
    }

    data class Summary(
        val count: Int,
        /** 历史采样里是否真的带电量计读数（false = 都是 v1.27 之前的老数据） */
        val historyHadCounter: Boolean,
        /** 电量计口径满电容量（mAh 中位数） */
        val gaugeFullMah: Double?,
        /** 电流积分口径满电容量（mAh 中位数） */
        val integratedFullMah: Double?,
        /** 积分 ÷ 电量计，中位数 */
        val ratio: Double?,
        /** 积分口径的离散度（相对标准差 %） */
        val spreadPercent: Double?
    ) {
        /** 健康度：电量计容量 ÷ 标称容量 */
        fun healthPercent(nominalMah: Int): Int? {
            if (nominalMah <= 0) return null
            val full = gaugeFullMah ?: return null
            return (full / nominalMah * 100).toInt().coerceIn(1, 150)
        }

        /** 电流读数是否系统性偏离（判定阈值 5%） */
        fun currentBias(): Double? = ratio?.let { if (abs(it - 1.0) < 0.05) null else it - 1.0 }
    }

    private fun median(values: List<Double>): Double? {
        if (values.isEmpty()) return null
        val s = values.sorted()
        val m = s.size / 2
        return if (s.size % 2 == 0) (s[m - 1] + s[m]) / 2 else s[m]
    }

    private fun spread(values: List<Double>): Double? {
        if (values.size < 3) return null
        val mean = values.average()
        if (mean <= 0) return null
        val varSum = values.sumOf { (it - mean) * (it - mean) }
        return Math.sqrt(varSum / (values.size - 1)) / mean * 100.0
    }
}
